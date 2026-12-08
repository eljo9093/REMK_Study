package eu.remk.study

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import java.io.File
import java.util.Locale

class StudyAudioService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "remk_study_audio_channel"
        const val NOTIF_ID = 4101

        const val ACTION_PLAY_FILE = "eu.remk.study.AUDIO_PLAY_FILE"
        const val ACTION_TOGGLE = "eu.remk.study.AUDIO_TOGGLE"
        const val ACTION_SEEK = "eu.remk.study.AUDIO_SEEK"
        const val ACTION_JUMP = "eu.remk.study.AUDIO_JUMP"
        const val ACTION_SPEED = "eu.remk.study.AUDIO_SPEED"
        const val ACTION_STOP = "eu.remk.study.AUDIO_STOP"

        // Native Lockscreen Active-Recall TTS Actions (v6.0)
        const val ACTION_TTS_START = "eu.remk.study.TTS_START"
        const val ACTION_TTS_SKIP = "eu.remk.study.TTS_SKIP"
        const val ACTION_TTS_STOP = "eu.remk.study.TTS_STOP"

        const val EXTRA_FILE_PATH = "file_path"
        const val EXTRA_TRACK_ID = "track_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_POS_MS = "pos_ms"
        const val EXTRA_DELTA_MS = "delta_ms"
        const val EXTRA_SPEED = "speed"

        const val EXTRA_TTS_QUEUE = "tts_queue"
        const val EXTRA_TTS_PAUSE = "tts_pause"
        const val EXTRA_TTS_RATE = "tts_rate"

        @Volatile
        var stateListener: ((String, Int, Int, Boolean, Float) -> Unit)? = null

        @Volatile
        var ttsStateListener: ((Int, Int, String, String, String, Boolean) -> Unit)? = null
    }

    private data class TtsCard(val q: String, val a: String)

    private var player: MediaPlayer? = null
    private lateinit var mediaSession: MediaSession
    private lateinit var audioManager: AudioManager
    private var focusRequest: AudioFocusRequest? = null

    private val handler = Handler(Looper.getMainLooper())
    private var currentTrackId: String = ""
    private var currentTitle: String = "RE:MK Study Hörbuch"
    private var currentSpeed: Float = 1.0f
    private var currentDurationMs: Int = 0

    // Native TTS Engine inside Foreground Service (survives screen lock!)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsActive = false
    private var ttsQueue: List<TtsCard> = emptyList()
    private var ttsIdx = 0
    private var ttsPauseSec = 6
    private var ttsRate = 1.0f
    private var ttsRemSec = 0
    private var pendingTtsStart = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            val mp = player
            if (mp != null) {
                try {
                    val pos = mp.currentPosition
                    val dur = mp.duration.coerceAtLeast(currentDurationMs)
                    currentDurationMs = dur
                    val playing = mp.isPlaying
                    notifyUi(pos, dur, playing)
                    updateSessionPlaybackState(pos.toLong(), playing)
                    if (playing) {
                        handler.postDelayed(this, 500L)
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private val ttsPauseTick = object : Runnable {
        override fun run() {
            if (!ttsActive || ttsIdx >= ttsQueue.size) return
            val item = ttsQueue[ttsIdx]
            if (ttsRemSec > 0) {
                val ph = "2 / 3 · Denkpause (${ttsRemSec}s)"
                notifyTtsUi(ttsIdx, ttsQueue.size, ph, item.q, "— Erst im Kopf selbst antworten! —", true)
                startOrUpdateTtsForeground(ph)
                ttsRemSec -= 1
                handler.postDelayed(this, 1000L)
            } else {
                val ph = "3 / 3 · Lösung & Erklärung"
                notifyTtsUi(ttsIdx, ttsQueue.size, ph, item.q, item.a, true)
                startOrUpdateTtsForeground(ph)
                speakTtsLine(item.a, "a_$ttsIdx")
            }
        }
    }

    private val ttsNextCardRunnable = Runnable {
        if (!ttsActive) return@Runnable
        ttsIdx += 1
        runCurrentTtsCard()
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createChannel()
        tts = TextToSpeech(this, this)

        mediaSession = MediaSession(this, "RemkStudyAudioSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { if (!ttsActive) resumePlayback() }
                override fun onPause() { if (ttsActive) stopTtsAndRelease() else pausePlayback() }
                override fun onFastForward() { if (ttsActive) skipTtsCard() else jumpBy(15000) }
                override fun onRewind() { if (!ttsActive) jumpBy(-15000) }
                override fun onSkipToNext() { if (ttsActive) skipTtsCard() }
                override fun onSeekTo(pos: Long) { if (!ttsActive) seekToMs(pos.toInt()) }
                override fun onStop() {
                    if (ttsActive) stopTtsAndRelease() else stopAndRelease()
                }
            })
            isActive = true
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.GERMAN
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    handler.post {
                        if (!ttsActive) return@post
                        val id = utteranceId ?: ""
                        if (id == "q_$ttsIdx") {
                            ttsRemSec = ttsPauseSec
                            handler.removeCallbacks(ttsPauseTick)
                            handler.post(ttsPauseTick)
                        } else if (id == "a_$ttsIdx") {
                            handler.removeCallbacks(ttsNextCardRunnable)
                            handler.postDelayed(ttsNextCardRunnable, 1100L)
                        }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    onDone(utteranceId)
                }
            })
            ttsReady = true
            if (pendingTtsStart && ttsActive) {
                pendingTtsStart = false
                runCurrentTtsCard()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_FILE -> {
                stopTtsInternal()
                val path = intent.getStringExtra(EXTRA_FILE_PATH) ?: return START_NOT_STICKY
                val tid = intent.getStringExtra(EXTRA_TRACK_ID) ?: ""
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "Hörbuch"
                val posMs = intent.getIntExtra(EXTRA_POS_MS, 0)
                val spd = intent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.5f, 2.5f)
                startFilePlayback(path, tid, title, posMs, spd)
            }
            ACTION_TOGGLE -> {
                val mp = player
                if (mp != null) {
                    if (mp.isPlaying) pausePlayback() else resumePlayback()
                }
            }
            ACTION_SEEK -> {
                val posMs = intent.getIntExtra(EXTRA_POS_MS, 0)
                seekToMs(posMs)
            }
            ACTION_JUMP -> {
                val delta = intent.getIntExtra(EXTRA_DELTA_MS, 0)
                jumpBy(delta)
            }
            ACTION_SPEED -> {
                val spd = intent.getFloatExtra(EXTRA_SPEED, 1.0f).coerceIn(0.5f, 2.5f)
                setSpeed(spd)
            }
            ACTION_STOP -> {
                stopTtsInternal()
                stopAndRelease()
            }
            ACTION_TTS_START -> {
                val rawJson = intent.getStringExtra(EXTRA_TTS_QUEUE) ?: "[]"
                val pauseS = intent.getIntExtra(EXTRA_TTS_PAUSE, 6).coerceIn(2, 20)
                val rateF = intent.getFloatExtra(EXTRA_TTS_RATE, 1.0f).coerceIn(0.7f, 1.6f)
                startTtsQueue(rawJson, pauseS, rateF)
            }
            ACTION_TTS_SKIP -> {
                skipTtsCard()
            }
            ACTION_TTS_STOP -> {
                stopTtsAndRelease()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        abandonFocus()
        try { player?.release() } catch (_: Exception) {}
        player = null
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        tts = null
        try { mediaSession.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun startTtsQueue(rawJson: String, pauseSec: Int, rate: Float) {
        handler.removeCallbacks(tickRunnable)
        try { player?.release() } catch (_: Exception) {}
        player = null

        val list = mutableListOf<TtsCard>()
        try {
            val arr = JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val q = o.optString("q", "").trim()
                val a = o.optString("a", "").trim()
                if (q.isNotEmpty()) list.add(TtsCard(q, a))
            }
        } catch (_: Exception) {}

        if (list.isEmpty()) {
            stopTtsAndRelease()
            return
        }

        ttsQueue = list
        ttsIdx = 0
        ttsPauseSec = pauseSec
        ttsRate = rate
        ttsActive = true

        requestFocus()
        updateMediaMetadata("RE:MK Active Recall (${list.size} Karten)", 0L)
        updateSessionPlaybackState(0L, true)
        startOrUpdateTtsForeground("Starte Active-Recall…")

        if (ttsReady) {
            pendingTtsStart = false
            runCurrentTtsCard()
        } else {
            pendingTtsStart = true
        }
    }

    private fun runCurrentTtsCard() {
        handler.removeCallbacks(ttsPauseTick)
        handler.removeCallbacks(ttsNextCardRunnable)
        if (!ttsActive) return
        if (ttsIdx >= ttsQueue.size) {
            notifyTtsUi(ttsQueue.size, ttsQueue.size, "Abgeschlossen", "", "", false)
            stopTtsAndRelease()
            return
        }
        val item = ttsQueue[ttsIdx]
        val ph = "1 / 3 · Frage hören"
        notifyTtsUi(ttsIdx, ttsQueue.size, ph, item.q, "— Erst im Kopf selbst antworten! —", true)
        startOrUpdateTtsForeground("Karte ${ttsIdx + 1}/${ttsQueue.size} · Frage")
        speakTtsLine(item.q, "q_$ttsIdx")
    }

    private fun speakTtsLine(text: String, uid: String) {
        try {
            tts?.setSpeechRate(ttsRate)
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, uid)
        } catch (_: Exception) {
            skipTtsCard()
        }
    }

    private fun skipTtsCard() {
        if (!ttsActive) return
        handler.removeCallbacks(ttsPauseTick)
        handler.removeCallbacks(ttsNextCardRunnable)
        try { tts?.stop() } catch (_: Exception) {}
        ttsIdx += 1
        runCurrentTtsCard()
    }

    private fun stopTtsInternal() {
        ttsActive = false
        pendingTtsStart = false
        handler.removeCallbacks(ttsPauseTick)
        handler.removeCallbacks(ttsNextCardRunnable)
        try { tts?.stop() } catch (_: Exception) {}
    }

    private fun stopTtsAndRelease() {
        stopTtsInternal()
        notifyTtsUi(ttsIdx, ttsQueue.size, "Gestoppt", "", "", false)
        abandonFocus()
        updateSessionPlaybackState(0L, false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notifyTtsUi(idx: Int, total: Int, phase: String, qText: String, aText: String, active: Boolean) {
        ttsStateListener?.invoke(idx, total, phase, qText, aText, active)
    }

    private fun startOrUpdateTtsForeground(subText: String) {
        val openIntent = PendingIntent.getActivity(
            this, 200,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val skipAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_next),
            "Nächste",
            serviceActionIntent(ACTION_TTS_SKIP, 201)
        ).build()
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "Stopp",
            serviceActionIntent(ACTION_TTS_STOP, 202)
        ).build()

        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("RE:MK Active-Recall-Hörmodus")
            .setContentText(subText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(skipAction)
            .addAction(stopAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1)
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startFilePlayback(path: String, tid: String, title: String, startPosMs: Int, spd: Float) {
        val file = File(path)
        if (!file.exists()) return
        handler.removeCallbacks(tickRunnable)
        try { player?.release() } catch (_: Exception) {}
        player = null

        currentTrackId = tid
        currentTitle = title
        currentSpeed = spd

        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.prepare()
            currentDurationMs = mp.duration.coerceAtLeast(1)
            if (startPosMs in 1 until currentDurationMs) {
                mp.seekTo(startPosMs)
            }
            try {
                mp.playbackParams = mp.playbackParams.setSpeed(currentSpeed)
            } catch (_: Exception) {}

            mp.setOnCompletionListener {
                handler.removeCallbacks(tickRunnable)
                notifyUi(currentDurationMs, currentDurationMs, false)
                updateSessionPlaybackState(currentDurationMs.toLong(), false)
                startOrUpdateForeground(false)
            }

            player = mp
            requestFocus()
            mp.start()
            updateMediaMetadata(currentTitle, currentDurationMs.toLong())
            updateSessionPlaybackState(mp.currentPosition.toLong(), true)
            startOrUpdateForeground(true)
            notifyUi(mp.currentPosition, currentDurationMs, true)
            handler.postDelayed(tickRunnable, 400L)
        } catch (_: Exception) {
            stopAndRelease()
        }
    }

    private fun resumePlayback() {
        val mp = player ?: return
        try {
            requestFocus()
            try { mp.playbackParams = mp.playbackParams.setSpeed(currentSpeed) } catch (_: Exception) {}
            mp.start()
            updateSessionPlaybackState(mp.currentPosition.toLong(), true)
            startOrUpdateForeground(true)
            notifyUi(mp.currentPosition, currentDurationMs, true)
            handler.removeCallbacks(tickRunnable)
            handler.postDelayed(tickRunnable, 400L)
        } catch (_: Exception) {}
    }

    private fun pausePlayback() {
        val mp = player ?: return
        try {
            if (mp.isPlaying) mp.pause()
            handler.removeCallbacks(tickRunnable)
            updateSessionPlaybackState(mp.currentPosition.toLong(), false)
            startOrUpdateForeground(false)
            notifyUi(mp.currentPosition, currentDurationMs, false)
        } catch (_: Exception) {}
    }

    private fun seekToMs(targetMs: Int) {
        val mp = player ?: return
        try {
            val clamped = targetMs.coerceIn(0, currentDurationMs.coerceAtLeast(1))
            mp.seekTo(clamped)
            updateSessionPlaybackState(clamped.toLong(), mp.isPlaying)
            notifyUi(clamped, currentDurationMs, mp.isPlaying)
        } catch (_: Exception) {}
    }

    private fun jumpBy(deltaMs: Int) {
        val mp = player ?: return
        try {
            seekToMs(mp.currentPosition + deltaMs)
        } catch (_: Exception) {}
    }

    private fun setSpeed(spd: Float) {
        currentSpeed = spd.coerceIn(0.5f, 2.5f)
        val mp = player ?: return
        try {
            val wasPlaying = mp.isPlaying
            mp.playbackParams = mp.playbackParams.setSpeed(currentSpeed)
            if (!wasPlaying && mp.isPlaying) mp.pause()
            updateSessionPlaybackState(mp.currentPosition.toLong(), mp.isPlaying)
            startOrUpdateForeground(mp.isPlaying)
            notifyUi(mp.currentPosition, currentDurationMs, mp.isPlaying)
        } catch (_: Exception) {}
    }

    private fun stopAndRelease() {
        handler.removeCallbacks(tickRunnable)
        val lastPos = try { player?.currentPosition ?: 0 } catch (_: Exception) { 0 }
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        abandonFocus()
        updateSessionPlaybackState(lastPos.toLong(), false)
        notifyUi(lastPos, currentDurationMs, false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notifyUi(posMs: Int, durMs: Int, playing: Boolean) {
        stateListener?.invoke(currentTrackId, posMs, durMs, playing, currentSpeed)
    }

    private fun requestFocus() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    if (ttsActive) stopTtsAndRelease() else pausePlayback()
                }
            }
            .build()
        focusRequest = req
        audioManager.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    private fun updateMediaMetadata(title: String, durationMs: Long) {
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "RE:MK Study")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
            .build()
        mediaSession.setMetadata(meta)
    }

    private fun updateSessionPlaybackState(posMs: Long, playing: Boolean) {
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val pb = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_REWIND or
                PlaybackState.ACTION_FAST_FORWARD or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP
            )
            .setState(state, posMs, if (playing) currentSpeed else 0f)
            .build()
        mediaSession.setPlaybackState(pb)
    }

    private fun createChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "RE:MK Study Audio & Hörmodus",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Steuerung für Hörbücher und Active-Recall-Hörmodus im Hintergrund"
            setShowBadge(false)
        }
        mgr.createNotificationChannel(ch)
    }

    private fun serviceActionIntent(action: String, reqCode: Int, deltaMs: Int = 0): PendingIntent {
        val i = Intent(this, StudyAudioService::class.java).apply {
            this.action = action
            if (deltaMs != 0) putExtra(EXTRA_DELTA_MS, deltaMs)
        }
        return PendingIntent.getService(
            this, reqCode, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun startOrUpdateForeground(playing: Boolean) {
        val openIntent = PendingIntent.getActivity(
            this, 100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val rewAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_rew),
            "-15s",
            serviceActionIntent(ACTION_JUMP, 101, -15000)
        ).build()

        val playPauseAction = Notification.Action.Builder(
            Icon.createWithResource(
                this,
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            ),
            if (playing) "Pause" else "Abspielen",
            serviceActionIntent(ACTION_TOGGLE, 102)
        ).build()

        val fwdAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_ff),
            "+15s",
            serviceActionIntent(ACTION_JUMP, 103, 15000)
        ).build()

        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "Stopp",
            serviceActionIntent(ACTION_STOP, 104)
        ).build()

        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(currentTitle)
            .setContentText(if (playing) "Hörbuch läuft · ${currentSpeed}×" else "Pausiert")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openIntent)
            .setOngoing(playing)
            .addAction(rewAction)
            .addAction(playPauseAction)
            .addAction(fwdAction)
            .addAction(stopAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }
}
