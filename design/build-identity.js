// Run by design/build-identity.py inside Sketch. Context: {sketch, wordmark, font}.
//
// Sets the identity in Google Sans Flex in design/sketch/FeurStagram.sketch:
// redraws the "Marque / Mot-symbole" component from the shaped outlines, lays out
// the compositions, logos and banners around its width, and moves the shared text
// styles and the rules page to the new typeface. Everything else is kept.
(() => {
const sketch = require('sketch/dom');
Mocha.sharedRuntime().loadFrameworkWithName_inDirectory('CoreText', '/System/Library/Frameworks');
CTFontManagerRegisterFontsForURL(NSURL.fileURLWithPath(context.font), 1, null);

const wordmark = JSON.parse(String(NSString.stringWithContentsOfFile_encoding_error(context.wordmark, 4, null)));
const W = wordmark.width, H = wordmark.height;
const GAP = 36, SYMBOL = 96, MARGIN = 24;
const HORIZONTAL = SYMBOL + GAP + W;
// In the horizontal composition the symbol is centred on the capitals (cap top of the F
// to the baseline), not on the whole wordmark, whose box includes the descender of the g.
const F = wordmark.letters[0].frame;
const LIFT = (F[1] + F[1] + F[3]) / 2 - SYMBOL / 2;
const SYMBOL_Y = Math.max(0, LIFT), WORD_Y = Math.max(0, -LIFT);
const ROW = Math.max(SYMBOL_Y + SYMBOL, WORD_Y + H);
const R = (x, y, w, h) => new sketch.Rectangle(x, y, w, h);

const doc = sketch.Document.open(NSURL.fileURLWithPath(context.sketch));
const all = doc.pages.reduce((list, page) => list.concat(page.layers), []);
const named = name => {
  const found = all.find(layer => layer.name === name);
  if (!found) throw new Error('Calque introuvable : ' + name);
  return found;
};
const children = (parent, name) => parent.layers.filter(layer => layer.name === name);

// The wordmark component: new outlines, same fills as the old ones.
const master = named('Marque / Mot-symbole');
const outer = master.layers[0];
const contours = outer.layers[0];
// Parents first, so no resizing constraint rescales what is set inside them.
master.frame = R(master.frame.x, master.frame.y, W, H);
outer.frame = R(0, 0, W, H);
contours.frame = R(0, 0, W, H);
const fills = contours.layers[0].style.fills.map(fill => fill.swatch ? {fill: 'Color', swatch: fill.swatch} : {fill: 'Color', color: fill.color});
contours.layers.slice().forEach(layer => layer.remove());
contours.name = 'Contours / Google Sans Flex 780';
wordmark.letters.forEach(letter => {
  const shape = sketch.ShapePath.fromSVGPath(letter.path);
  shape.parent = contours;
  shape.name = letter.name;
  shape.frame = R(...letter.frame);
  shape.style = {fills: fills.map(fill => Object.assign({}, fill)), borders: []};
});

// Compositions: 36 units between symbol and wordmark; the square one keeps its 512 width.
const horizontal = named('Composition / Horizontale');
const OLD_ROW = horizontal.frame.height;
horizontal.frame = R(horizontal.frame.x, horizontal.frame.y, HORIZONTAL, ROW);
children(horizontal, 'Marque / Mot-symbole').forEach(instance => { instance.frame = R(SYMBOL + GAP, WORD_Y, W, H); });
children(horizontal, 'Marque / Symbole').forEach(instance => { instance.frame = R(0, SYMBOL_Y, SYMBOL, SYMBOL); });
const square = named('Composition / Carrée');
children(square, 'Marque / Mot-symbole').forEach(instance => { instance.frame = R(64, 373, 512, 512 * H / W); });

// Logo artboards: the content plus 24 on every side.
['ink', 'paper'].forEach(tone => {
  const word = named('wordmark-' + tone);
  word.frame = R(word.frame.x, word.frame.y, W + 2 * MARGIN, H + 2 * MARGIN);
  word.layers.forEach(layer => { layer.frame = R(MARGIN, MARGIN, W, H); });
  const row = named('horizontal-' + tone);
  row.frame = R(row.frame.x, row.frame.y, HORIZONTAL + 2 * MARGIN, ROW + 2 * MARGIN);
  row.layers.forEach(layer => { layer.frame = R(MARGIN, MARGIN, HORIZONTAL, ROW); });
});

// Every other horizontal composition keeps its scale (the wordmark's size), and its
// centre when it was centred.
all.forEach(board => {
  if (!board.layers || ['horizontal-ink', 'horizontal-paper'].includes(board.name)) return;
  children(board, 'Composition / Horizontale').forEach(instance => {
    const f = instance.frame, scale = f.height / OLD_ROW;
    const width = HORIZONTAL * scale, height = ROW * scale;
    const centred = Math.abs(f.x + f.width / 2 - board.frame.width / 2) < 1;
    const middle = f.y + f.height / 2;
    instance.frame = R(centred ? (board.frame.width - width) / 2 : f.x, middle - height / 2, width, height);
  });
});

// Shared text styles: Google Sans Flex, rounded for display and titles, plain for text.
const weights = {Display: 750, Titre: 650, Corps: 400, 'Légende': 500};
doc.sharedTextStyles.forEach(shared => {
  const role = shared.name.split(' / ').pop();
  const style = shared.style;
  style.fontFamily = 'Google Sans Flex';
  const axes = style.fontAxes;
  if (!axes) throw new Error('Google Sans Flex n’est pas chargée');
  axes.Weight.value = weights[role] || 500;
  axes.Roundness.value = role === 'Corps' ? 0 : 100;
  if (axes['Optical Size']) axes['Optical Size'].value = Math.min(style.fontSize, 144);
  style.fontAxes = axes;
  shared.style = style;
  shared.getAllInstancesLayers().forEach(layer => layer.style.syncWithSharedStyle(shared));
});

// The rules page describes the new wordmark.
all.forEach(board => (board.layers || []).forEach(layer => {
  if (layer.type === 'Text' && layer.text.indexOf('Inter Black 900') === 0) {
    layer.text = 'Google Sans Flex, graisse 780, terminaisons arrondies (ROND 100), taille optique 144. '
      + 'Approche de −2 % du corps. Les contours du mot-symbole se modifient dans le composant.';
  }
}));

// Saving is asynchronous: keep the script alive until it is done.
coscript.setShouldKeepAround(true);
doc.save(error => {
  doc.close();
  coscript.setShouldKeepAround(false);
  if (error) throw error;
});
})();
