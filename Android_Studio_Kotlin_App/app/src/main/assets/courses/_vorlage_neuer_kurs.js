// =========================================================================
// VORLAGE für eine eigene modulare Kurs-Datenbank (.js)
// So fügst du später weitere feste Kurse hinzu:
// 1. Datei duplizieren (z. B. courses/otl_a_lizenz.js)
// 2. Unten id, title, modules, questions & flashcards ausfüllen
// 3. In index.html <script src="courses/otl_a_lizenz.js"></script> ergänzen
// (Alternativ kannst du Kurse jederzeit direkt in der App als .json importieren!)
// =========================================================================
/*
(function() {
  window.REMK_BUILTIN_COURSES = window.REMK_BUILTIN_COURSES || [];
  window.REMK_BUILTIN_COURSES.push({
    id: "mein_neuer_kurs",
    builtin: true,
    title: "Mein neuer Kurs",
    subtitle: "Skript · 50 Fragen",
    examCount: 30,
    examMinutes: 45,
    examGoalPct: 75,
    hasDynamics: false,
    defaultPdfOffset: 0,
    modules: [{ id: 1, name: "M1: Grundlagen" }],
    mnemonics: [["💡 Merksatz", "Kurze Eselsbrücke"]],
    questions: [
      { id: "NK_01", mod: 1, type: "mc", q: "Fragetext?", opts: ["A","B","C","D"], correct: [0,2], page: "S. 10", beleg: "Wörtliches Zitat", exp: "Erklärung" }
    ],
    flashcards: [
      { id: "NK_FC1", cat: "Grundlagen", front: "Begriff", hint: "Tipp", back: "<b>Antwort</b>", page: "S. 10" }
    ]
  });
})();
*/
