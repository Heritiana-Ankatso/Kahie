// UI strings: French and English (decision D5 recommendation).

const STRINGS = {
  en: {
    library: 'Library', search: 'Search notebooks, pages, text, maths…', newNotebook: 'New notebook',
    newPage: 'New page', import: 'Import', backup: 'Back up everything', untitled: 'Untitled',
    notebook: 'Notebook', myNotebook: 'My notebook', pages: 'pages', pageOne: 'page', page: 'Page', rename: 'Rename',
    delete: 'Delete', duplicate: 'Duplicate', export: 'Export', color: 'Colour', cancel: 'Cancel', ok: 'OK',
    confirmDeleteNotebook: 'Delete the notebook “{0}” and all its pages?', confirmDeletePage: 'Delete this page?',
    simple: 'Simple', advanced: 'Advanced', mode: 'Mode',
    pen: 'Pen', highlighter: 'Highlighter', eraser: 'Eraser', select: 'Select', text: 'Text', math: 'Maths',
    plot: 'Plot', image: 'Image', shapes: 'Tidy shapes', hand: 'Pan', undo: 'Undo', redo: 'Redo',
    template: 'Paper', size: 'Size', blank: 'Blank', lined: 'Lined', grid: 'Squared', dots: 'Dotted', axes: 'Axes', seyes: 'Seyès (French school)', chalk_black: 'Blackboard', chalk_green: 'Green chalkboard', chalk_grey: 'Grey chalkboard', cornell: 'Cornell notes', cornellCues: 'Cues', cornellNotes: 'Notes', cornellSummary: 'Summary',
    customSize: 'Custom…', width: 'Width', height: 'Height', customBad: 'Each side must be between {0} and {1} mm.',
    infinite: 'Infinite canvas', exportPng: 'Image (PNG)', exportJpeg: 'Photo (JPEG)', exportSvg: 'Vector (SVG)', print: 'Print / PDF',
    exportNotebook: 'Notebook file (.kahie)', printNotebook: 'Print notebook / PDF', importPdf: 'Import PDF to annotate',
    fitPage: 'Fit to screen', more: 'More', back: 'Back', prevPage: 'Previous page', zoomLevel: 'Zoom (100 % = actual size)', viewport: 'Part of the page in view (drag to move)', nextPage: 'Next page',
    fingerDraw: 'Draw with finger', mathPrompt: 'LaTeX maths, e.g. \\frac{a}{b} or x^2+1', textPrompt: 'Type text…',
    plotTitle: 'Function plot', plotExprs: 'Functions (one per line), e.g. y = x^2 - 1, or none for an empty frame', range: 'Window',
    showRaw: 'Show my ink', showShape: 'Tidy shape', edit: 'Edit', saved: 'Saved', saving: 'Saving…',
    notSaved: 'Storage blocked: work will not be kept after closing.', importDone: 'Imported {0} notebook(s).',
    importFail: 'This file could not be imported.', pdfLoading: 'Reading PDF… page {0}/{1}', welcome: 'Welcome to Kahie',
    welcomeText: 'Write with your stylus or finger. Tap “Advanced” for maths, plots and shapes.', language: 'Language',
    help: 'Help', helpText: 'Write with the pen. Hold still at the end of a stroke to tidy it into a shape. Two fingers move and zoom.',
    install: 'Install app', clear: 'Clear page', confirmClear: 'Remove everything on this page?', width: 'Width',
    small: 'Small', medium: 'Medium', large: 'Large', sizes: 'Sizes', sizesFor: 'Sizes for the {0}, saved for this tool only.', sizeHold: 'press and hold to change', reset: 'Reset', sizeBad: 'Each size must be between {0} and {1} mm.',
    customColor: 'Custom colour', colorHold: 'press and hold to change', captureColor: 'Capture a colour from the screen', captureHint: 'Tap the page to take the colour under your finger.', customColors: 'Custom colours kept on the bar', moveUp: 'Move up', moveDown: 'Move down', open: 'Open', addPageAfter: 'Add a page',
    settings: 'Settings', theme: 'Theme', themeAuto: 'Auto (system)', themeLight: 'Light', themeDark: 'Dark',
    shortcuts: 'Keyboard shortcuts', scDelete: 'Delete selection', scDuplicate: 'Duplicate selection', scZoom: 'Zoom in / out',
    scPan: 'Pan with the mouse (hold)', scDeselect: 'Deselect / close', scSearch: 'Search the library',
    clearSearch: 'Clear search', noResultsFor: 'Nothing found for “{0}”.', noResultsHint: 'Try another word, or check the spelling.',
    emptyTitle: 'Your shelf is empty', emptyText: 'Start a notebook to write, sketch and do maths with your stylus.',
    dismiss: 'Dismiss', saveError: 'Not saved', tools: 'Tools', style: 'Colour and width', renameNotebook: 'Rename notebook',
    'A3-landscape': 'A3 landscape', 'A4-landscape': 'A4 landscape', 'A5-landscape': 'A5 landscape', letter: 'Letter', 'letter-landscape': 'Letter landscape',
    'ratio-16x9': 'Whiteboard 16:9', 'ratio-16x10': 'Whiteboard 16:10', 'ratio-4x3': 'Whiteboard 4:3', 'ratio-3x2': 'Whiteboard 3:2', 'ratio-21x9': 'Whiteboard 21:9',
    pageTitle: 'Page title', pageSetup: 'Paper and size…', pdfImported: 'Imported {0} page(s).', noShape: 'No shape recognised.',
    shapesOn: 'Tidy shapes: on', shapesOff: 'Tidy shapes: off', plotError: 'Cannot read “{0}”: {1}', ctrlEnter: 'Ctrl+Enter to confirm',
    eraseWhole: 'Stroke', erasePart: 'Part', eraseMode: 'Eraser mode', eraseWholeHint: 'Erase whole strokes', erasePartHint: 'Erase only the part you rub', eraseGrow: 'Grows when rubbed', eraseGrowHint: 'The eraser gets bigger when you rub frantically',
    fullscreen: 'Full screen', pasted: 'Pasted.', pasteTooBig: 'That text is too long to paste.',
    allTools: 'Tools', toolsSetup: 'Set up for', showAdvanced: 'Show advanced tools', getExtras: 'Get more tools (optional download)…',
    pNotes: 'Notes', pMaths: 'Maths', pTeach: 'Teaching', pSketch: 'Sketching', tagAdvanced: 'Advanced', tagExtra: 'Extra',
    cWrite: 'Write', cErase: 'Erase and select', cInsert: 'Insert', cMaths: 'Maths and shapes', cGeometry: 'Geometry', cPresent: 'Presenting', cOptions: 'Writing comfort',
    extras: 'Extras', extrasTitle: 'Kahie Extras', extrasMenu: 'Extras (optional download)…',
    extrasIntro: 'Kahie is complete without this. Download the extras only if you want these tools; they then work offline and you can remove them at any time.',
    exGeometry: 'Geometry', exGeometryText: 'A ruler and a protractor in centimetres. Draw along the ruler’s edge to get a straight line with its length.',
    exPresent: 'Presenting', exPresentText: 'Laser pointer, a curtain to reveal the page step by step, a countdown timer, and a replay of the page.',
    exPapers: 'More paper', exPapersText: 'Wide ruled, small squares, millimetre and graph paper, music staves, weekly planner, checklist and meeting notes.',
    exComfort: 'Writing comfort', exComfortText: 'Pen stabilisation for a steadier line, and snapping to the grid.',
    exDownload: 'Download', exRemove: 'Remove', exClose: 'Close', exInstalled: 'Installed ({0}). It works offline.', exNotInstalled: 'Not downloaded.',
    exDownloading: 'Downloading… {0}/{1}', exFailed: 'The download failed. Check the connection and try again.', exRemoved: 'Extras removed.', exReady: 'Extras ready. Open a page to use them.',
    exConfirmRemove: 'Remove the extras? Pages that use their paper will show as blank paper until you download them again.',
  },
  fr: {
    library: 'Bibliothèque', search: 'Chercher carnets, pages, texte, maths…', newNotebook: 'Nouveau carnet',
    newPage: 'Nouvelle page', import: 'Importer', backup: 'Tout sauvegarder', untitled: 'Sans titre',
    notebook: 'Carnet', myNotebook: 'Mon carnet', pages: 'pages', pageOne: 'page', page: 'Page', rename: 'Renommer',
    delete: 'Supprimer', duplicate: 'Dupliquer', export: 'Exporter', color: 'Couleur', cancel: 'Annuler', ok: 'OK',
    confirmDeleteNotebook: 'Supprimer le carnet « {0} » et toutes ses pages ?', confirmDeletePage: 'Supprimer cette page ?',
    simple: 'Simple', advanced: 'Avancé', mode: 'Mode',
    pen: 'Stylo', highlighter: 'Surligneur', eraser: 'Gomme', select: 'Sélection', text: 'Texte', math: 'Maths',
    plot: 'Courbe', image: 'Image', shapes: 'Formes nettes', hand: 'Déplacer', undo: 'Annuler', redo: 'Rétablir',
    template: 'Papier', size: 'Format', blank: 'Blanc', lined: 'Ligné', grid: 'Quadrillé', dots: 'Pointillé', axes: 'Repère', seyes: 'Seyès', chalk_black: 'Tableau noir', chalk_green: 'Tableau vert', chalk_grey: 'Tableau gris', cornell: 'Notes Cornell', cornellCues: 'Questions', cornellNotes: 'Notes', cornellSummary: 'Résumé',
    customSize: 'Personnalisé…', width: 'Largeur', height: 'Hauteur', customBad: 'Chaque côté doit mesurer entre {0} et {1} mm.',
    infinite: 'Toile infinie', exportPng: 'Image (PNG)', exportJpeg: 'Photo (JPEG)', exportSvg: 'Vectoriel (SVG)', print: 'Imprimer / PDF',
    exportNotebook: 'Fichier carnet (.kahie)', printNotebook: 'Imprimer le carnet / PDF', importPdf: 'Importer un PDF à annoter',
    fitPage: 'Ajuster à l’écran', more: 'Plus', back: 'Retour', prevPage: 'Page précédente', zoomLevel: 'Zoom (100 % = taille réelle)', viewport: 'Partie de la page affichée (glisser pour déplacer)', nextPage: 'Page suivante',
    fingerDraw: 'Écrire au doigt', mathPrompt: 'Maths LaTeX, ex. \\frac{a}{b} ou x^2+1', textPrompt: 'Écrire du texte…',
    plotTitle: 'Courbe de fonction', plotExprs: 'Fonctions (une par ligne), ex. y = x^2 - 1, ou rien pour un repère vide', range: 'Fenêtre',
    showRaw: 'Voir mon tracé', showShape: 'Forme nette', edit: 'Modifier', saved: 'Enregistré', saving: 'Enregistrement…',
    notSaved: 'Stockage bloqué : le travail ne sera pas conservé après fermeture.', importDone: '{0} carnet(s) importé(s).',
    importFail: 'Ce fichier n’a pas pu être importé.', pdfLoading: 'Lecture du PDF… page {0}/{1}', welcome: 'Bienvenue dans Kahie',
    welcomeText: 'Écrivez au stylet ou au doigt. Touchez « Avancé » pour les maths, courbes et formes.', language: 'Langue',
    help: 'Aide', helpText: 'Écrivez au stylo. Restez immobile en fin de trait pour le transformer en forme nette. Deux doigts déplacent et zooment.',
    install: 'Installer l’appli', clear: 'Effacer la page', confirmClear: 'Tout effacer sur cette page ?', width: 'Épaisseur',
    small: 'Petit', medium: 'Moyen', large: 'Grand', sizes: 'Tailles', sizesFor: 'Tailles pour : {0} (réglées pour cet outil seulement).', sizeHold: 'appui long pour changer', reset: 'Réinitialiser', sizeBad: 'Chaque taille doit être entre {0} et {1} mm.',
    customColor: 'Couleur perso', colorHold: 'appui long pour changer', captureColor: 'Capturer une couleur à l’écran', captureHint: 'Touchez la page pour prendre la couleur sous votre doigt.', customColors: 'Couleurs perso gardées dans la barre', moveUp: 'Monter', moveDown: 'Descendre', open: 'Ouvrir', addPageAfter: 'Ajouter une page',
    settings: 'Réglages', theme: 'Thème', themeAuto: 'Auto (système)', themeLight: 'Clair', themeDark: 'Sombre',
    shortcuts: 'Raccourcis clavier', scDelete: 'Supprimer la sélection', scDuplicate: 'Dupliquer la sélection', scZoom: 'Zoom avant / arrière',
    scPan: 'Déplacer à la souris (maintenir)', scDeselect: 'Désélectionner / fermer', scSearch: 'Chercher dans la bibliothèque',
    clearSearch: 'Effacer la recherche', noResultsFor: 'Aucun résultat pour « {0} ».', noResultsHint: 'Essayez un autre mot, ou vérifiez l’orthographe.',
    emptyTitle: 'Votre étagère est vide', emptyText: 'Créez un carnet pour écrire, dessiner et faire des maths au stylet.',
    dismiss: 'Fermer', saveError: 'Non enregistré', tools: 'Outils', style: 'Couleur et épaisseur', renameNotebook: 'Renommer le carnet',
    'A3-landscape': 'A3 paysage', 'A4-landscape': 'A4 paysage', 'A5-landscape': 'A5 paysage', letter: 'Lettre US', 'letter-landscape': 'Lettre US paysage',
    'ratio-16x9': 'Tableau 16:9', 'ratio-16x10': 'Tableau 16:10', 'ratio-4x3': 'Tableau 4:3', 'ratio-3x2': 'Tableau 3:2', 'ratio-21x9': 'Tableau 21:9',
    pageTitle: 'Titre de la page', pageSetup: 'Papier et format…', pdfImported: '{0} page(s) importée(s).', noShape: 'Aucune forme reconnue.',
    shapesOn: 'Formes nettes : activées', shapesOff: 'Formes nettes : désactivées', plotError: 'Illisible « {0} » : {1}', ctrlEnter: 'Ctrl+Entrée pour valider',
    eraseWhole: 'Trait', erasePart: 'Partie', eraseMode: 'Mode de la gomme', eraseWholeHint: 'Effacer les traits entiers', erasePartHint: 'Effacer seulement la partie frottée', eraseGrow: 'Grandit si frotté', eraseGrowHint: 'La gomme grossit quand vous frottez frénétiquement',
    fullscreen: 'Plein écran', pasted: 'Collé.', pasteTooBig: 'Ce texte est trop long pour être collé.',
    allTools: 'Outils', toolsSetup: 'Configurer pour', showAdvanced: 'Afficher les outils avancés', getExtras: 'Obtenir plus d’outils (téléchargement facultatif)…',
    pNotes: 'Notes', pMaths: 'Maths', pTeach: 'Enseigner', pSketch: 'Dessin', tagAdvanced: 'Avancé', tagExtra: 'Extra',
    cWrite: 'Écrire', cErase: 'Effacer et sélectionner', cInsert: 'Insérer', cMaths: 'Maths et formes', cGeometry: 'Géométrie', cPresent: 'Présentation', cOptions: 'Confort d’écriture',
    extras: 'Extras', extrasTitle: 'Extras Kahie', extrasMenu: 'Extras (téléchargement facultatif)…',
    extrasIntro: 'Kahie est complet sans cela. Téléchargez les extras seulement si ces outils vous servent ; ils fonctionnent ensuite hors ligne et se suppriment à tout moment.',
    exGeometry: 'Géométrie', exGeometryText: 'Une règle et un rapporteur en centimètres. Tracez le long du bord de la règle pour obtenir un trait droit et sa longueur.',
    exPresent: 'Présentation', exPresentText: 'Pointeur laser, cache à faire glisser pour dévoiler la page peu à peu, minuteur, et relecture de la page.',
    exPapers: 'Plus de papiers', exPapersText: 'Grandes lignes, petits carreaux, papier millimétré et quadrillé, portées musicales, planning de la semaine, liste à cocher et compte rendu de réunion.',
    exComfort: 'Confort d’écriture', exComfortText: 'Stabilisation du stylo pour un trait plus sûr, et aimant du quadrillage.',
    exDownload: 'Télécharger', exRemove: 'Supprimer', exClose: 'Fermer', exInstalled: 'Installés ({0}). Ils fonctionnent hors ligne.', exNotInstalled: 'Non téléchargés.',
    exDownloading: 'Téléchargement… {0}/{1}', exFailed: 'Le téléchargement a échoué. Vérifiez la connexion et réessayez.', exRemoved: 'Extras supprimés.', exReady: 'Extras prêts. Ouvrez une page pour les utiliser.',
    exConfirmRemove: 'Supprimer les extras ? Les pages qui utilisent leur papier s’afficheront en blanc jusqu’à un nouveau téléchargement.',
  },
};

// Optional modules (the Kahie Extras) add their own strings: addStrings({ en: {…}, fr: {…} }).
export function addStrings(more) {
  for (const l of Object.keys(more)) if (STRINGS[l]) Object.assign(STRINGS[l], more[l]);
}

let lang = 'en';
try { lang = localStorage.getItem('kahie.lang') || ''; } catch {}
if (!STRINGS[lang]) lang = (navigator.language || 'en').toLowerCase().startsWith('fr') ? 'fr' : 'en';

export function t(key, ...args) {
  const s = STRINGS[lang][key] ?? STRINGS.en[key] ?? key;
  return s.replace(/\{(\d)\}/g, (_, i) => args[i] ?? '');
}

export const getLang = () => lang;
// `remember` = false applies the language without storing it, so an unchosen language keeps following the device.
export function setLang(l, remember = true) {
  lang = STRINGS[l] ? l : 'en';
  if (remember) try { localStorage.setItem('kahie.lang', lang); } catch {}
  document.documentElement.lang = lang;
}
export const LANGS = { en: 'English', fr: 'Français' };
