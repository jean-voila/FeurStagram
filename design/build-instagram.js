// Run inside Sketch with sketchtool run-script and context.repository set to the root:
//
//   /Applications/Sketch.app/Contents/MacOS/sketchtool run-script \
//     'eval(String(NSString.stringWithContentsOfFile_encoding_error(context.repository + "/design/build-instagram.js", 4, null)))' \
//     --context='{"repository":"/path/to/FeurStagram","output":"/path/to/exports"}' --without-activating=YES
//
// Rebuilds design/sketch/feurstagram-instagram.sketch: the same six panels as stories
// (1080 x 1920) and carousel posts (1080 x 1350), laid out like Messenfeur's and Spotifeur's,
// in FeurStagram's monochrome identity and Google Sans Flex, plus a last story with the name
// and an empty band above Instagram's bottom bar for a link sticker. Plain descriptions and
// screenshots from design/screens/; no numbering. context.output (outside the repository)
// optionally receives the PNGs, in Story/ and Carrousel/.
(() => { try {
const sketch = require('sketch/dom');
const root = context.repository;
Mocha.sharedRuntime().loadFrameworkWithName_inDirectory('CoreText', '/System/Library/Frameworks');
CTFontManagerRegisterFontsForURL(NSURL.fileURLWithPath(root + '/design/fonts/GoogleSansFlex.ttf'), 1, null);

// Brand palette (design/guidelines/brand-guidelines.md), monochrome.
const C = {
  ink: '#050505', paper: '#F7F7F7', surface: '#121212', hover: '#1C1C1C', line: '#303030',
  secondary: '#C7C7C7', muted: '#A3A3A3', shape: '#1F1F1F', deep: '#0A0A0A',
};
const R = (x, y, w, h) => new sketch.Rectangle(x, y, w, h);
const symbolPath = (() => {
  const svg = String(NSString.stringWithContentsOfFile_encoding_error(root + '/design/svg/symbol-paper.svg', 4, null));
  return svg.match(/<path d="([^"]+)"/)[1];
})();

const doc = new sketch.Document();
doc.colorSpace = sketch.Document.ColorSpace.sRGB;
Object.keys(C).forEach(key => doc.colors.push({name: key, color: C[key]}));
const storyPage = doc.pages[0]; storyPage.name = 'Stories';
const postPage = new sketch.Page({parent: doc, name: 'Carousel'});

function gradient(a, b) {
  return {fillType: 'Gradient', gradient: {gradientType: 'Linear', from: {x: 0, y: 0}, to: {x: 1, y: 1},
    stops: [{position: 0, color: a}, {position: 1, color: b}]}};
}
function rectangle(parent, name, x, y, w, h, radius, fill, extra) {
  return new sketch.ShapePath({parent, name, frame: R(x, y, w, h),
    style: Object.assign({fills: [fill], borders: [], corners: {radii: radius}}, extra || {})});
}
// The symbol: rounded square with the open lens, on the 96 grid.
function symbol(parent, name, x, y, size, fill, shadow) {
  const shape = sketch.ShapePath.fromSVGPath(symbolPath);
  shape.parent = parent; shape.name = name; shape.frame = R(x, y, size, size);
  shape.style = {fills: [fill], borders: [],
    shadows: shadow ? [{color: '#00000080', blur: 60, x: 0, y: 24}] : []};
  return shape;
}
function text(parent, name, value, x, y, size, color, weight, width, align, roundness) {
  const layer = new sketch.Text({parent, name, text: value, frame: R(x, y, width || 1000, size * 1.5),
    fixedWidth: Boolean(width), style: {fontFamily: 'Google Sans Flex', fontSize: size, lineHeight: Math.round(size * 1.22),
      textColor: color, alignment: align || 'left', kerning: size >= 60 ? -size * 0.02 : 0}});
  const axes = layer.style.fontAxes;
  if (!axes) throw new Error('Google Sans Flex was not loaded');
  axes.Roundness.value = roundness === undefined ? 100 : roundness;
  axes.Weight.value = weight || 500;
  if (axes['Optical Size']) axes['Optical Size'].value = Math.min(size, 144);
  layer.style.fontAxes = axes;
  if (!width) layer.adjustToFit();
  layer.name = name;
  return layer;
}
function board(page, name, w, h, x) {
  const b = new sketch.Group({parent: page, name, groupBehavior: sketch.GroupBehavior.Frame, frame: R(x, 0, w, h),
    style: {fills: [C.ink]}, exportFormats: [{fileFormat: 'png', size: '1x'}]});
  const mask = rectangle(b, 'Canvas mask', 0, 0, w, h, 0, C.ink);
  mask.masksSiblings = true;
  mask.maskMode = sketch.Layer.MaskMode.Outline;
  return b;
}
// Two large symbols in the background, as Messenfeur's bubbles and Spotifeur's cookies.
function backgroundShapes(b, w, h, mirrored) {
  const bg = new sketch.Group({parent: b, name: 'Background / Symbols'});
  const s = Math.max(w, h);
  symbol(bg, 'Symbol / Large', mirrored ? w - s * 0.44 : -s * 0.18, h - s * 0.38, s * 0.62, gradient(C.shape, C.deep), true);
  symbol(bg, 'Symbol / Corner', mirrored ? -s * 0.14 : w - s * 0.3, -s * 0.2, s * 0.46, gradient('#191919', C.deep), true);
  return bg;
}
// A phone, drawn flat: the screenshot keeps its 1080 x 2410 ratio.
function phone(parent, label, file, x, y, screenWidth) {
  const scale = screenWidth / 440, bezel = 12 * scale, h = screenWidth * 2410 / 1080;
  const g = new sketch.Group({parent, name: 'Phone / ' + label, frame: R(x, y, screenWidth + 24 * scale, h + 24 * scale)});
  rectangle(g, 'Frame', 0, 0, screenWidth + 24 * scale, h + 24 * scale, 60 * scale, C.hover, {
    borders: [{color: '#3A3A3A', thickness: 2 * scale, position: 'Inside'}],
    shadows: [{color: '#000000B0', blur: 44 * scale, x: 0, y: 26 * scale}]});
  rectangle(g, 'Inner bezel', 4 * scale, 4 * scale, screenWidth + 16 * scale, h + 16 * scale, 56 * scale, '#000000');
  const clip = rectangle(g, 'Screen mask', bezel, bezel, screenWidth, h, 48 * scale, '#000000');
  clip.masksSiblings = true; clip.maskMode = sketch.Layer.MaskMode.Outline;
  new sketch.Image({parent: g, name: 'Screenshot / ' + file, image: root + '/design/screens/' + file + '.png',
    frame: R(bezel, bezel, screenWidth, h)});
  return g;
}
function logo(parent, x, y, size) { return symbol(parent, 'Logo', x, y, size, C.paper, false); }

const panels = [
  {name: 'intro', title: 'FeurStagram', body: 'A patched Instagram for Android, without the feed, Reels, Explore or ads.',
    kept: 'Messages · Stories · Search · Profiles · Notifications', files: ['home', 'settings']},
  {name: 'blocked', title: 'Blocked surfaces', body: 'Home feed, Explore, Reels, stories, Instants, notes, ads, suggested accounts and comments can each be hidden.',
    files: ['blocked']},
  {name: 'timer', title: 'Unlock timer', body: 'A daily or weekly time allowance during which the surfaces you pick work again.',
    files: ['unlock-timer', 'unlock-timer-allowance']},
  {name: 'navigation', title: 'Navigation bar', body: 'Choose the icons on the bottom bar and the page Instagram opens on.',
    files: ['navigation-bar']},
  {name: 'privacy', title: 'Privacy', body: 'Instagram’s usage analytics are blocked. Ghost mode hides read receipts, the typing indicator and story views.',
    files: ['privacy']},
  {name: 'availability', title: 'Free and open source', body: 'Android, on GitHub. The classic APK replaces Instagram; the clone APK installs next to it. Licensed under the GPL-3.0.',
    link: 'github.com/jean-voila/FeurStagram', files: []},
];

function socialPanel(page, panel, i, story, x) {
  const w = 1080, h = story ? 1920 : 1350;
  const b = board(page, String(i + 1).padStart(2, '0') + '-' + panel.name, w, h, x);
  backgroundShapes(b, w, h, i % 2 === 1);
  // Stories keep their text out of Instagram's top and bottom bars.
  const top = story ? 250 : 88, margin = 80;
  let y = top;
  if (panel.name === 'intro') {
    logo(b, margin, y, story ? 132 : 112);
    y += story ? 172 : 144;
    text(b, 'Name', panel.title, margin - 4, y, story ? 104 : 92, C.paper, 780);
    y += story ? 140 : 122;
  } else {
    logo(b, margin, y, 56);
    text(b, 'Brand', 'FeurStagram', margin + 72, y + 8, 32, C.paper, 750);
    y += story ? 110 : 92;
    text(b, 'Title', panel.title, margin - 2, y, story ? 76 : 64, C.paper, 700, w - 2 * margin);
    y += story ? 104 : 88;
  }
  const body = text(b, 'Description', panel.body, margin, y, story ? 36 : 31, C.secondary, 450, w - 2 * margin, 'left', 0);
  y += body.frame.height + (story ? 28 : 22);
  if (panel.kept) {
    text(b, 'Kept', panel.kept, margin, y, story ? 30 : 27, C.paper, 600, w - 2 * margin);
    y += story ? 70 : 56;
  }
  if (panel.link) {
    const link = text(b, 'Link', panel.link, margin, y, story ? 34 : 30, C.paper, 600);
    y += link.frame.height + (story ? 40 : 30);
  }
  y += story ? 40 : 30;
  // Phones bleed off the bottom edge: one large, or two staggered. Without one, the symbol.
  if (panel.files.length === 0) {
    const size = story ? 400 : 320;
    logo(b, (w - size) / 2, y + ((story ? h - 250 : h) - y - size) / 2 - 20, size);
  } else if (panel.files.length === 1) {
    const width = story ? 560 : 480;
    phone(b, panel.title, panel.files[0], (w - width - 24 * width / 440) / 2, y, width);
  } else {
    const width = story ? 440 : 390, outer = width + 24 * width / 440, gap = story ? 40 : 34;
    const left = (w - 2 * outer - gap) / 2;
    panel.files.forEach((file, k) => phone(b, panel.title + ' ' + (k + 1), file, left + k * (outer + gap), y + (k === 1 ? (story ? 90 : 70) : 0), width));
  }
  // One paper accent beside the header, where nothing else goes.
  const accent = rectangle(b, 'Accent', w - 200, top + (panel.name === 'intro' ? 40 : 8), 120, 38, 19, C.paper);
  accent.transform.rotation = -20;
  return b;
}

panels.forEach((panel, i) => {
  socialPanel(storyPage, panel, i, true, i * 1180);
  socialPanel(postPage, panel, i, false, i * 1180);
});
// Last story: the name, centred near the top; the lower part stays empty for a link sticker.
const last = board(storyPage, String(panels.length + 1).padStart(2, '0') + '-download', 1080, 1920, panels.length * 1180);
backgroundShapes(last, 1080, 1920, false);
logo(last, (1080 - 150) / 2, 300, 150);
text(last, 'Name', 'FeurStagram', 0, 486, 104, C.paper, 780, 1080, 'center');
const accent = rectangle(last, 'Accent', 880, 258, 120, 38, 19, C.paper);
accent.transform.rotation = -20;

coscript.setShouldKeepAround(true);
doc.save(NSURL.fileURLWithPath(root + '/design/sketch/feurstagram-instagram.sketch'), error => {
  if (error) console.log('ERROR ' + error);
  if (context.output) [[storyPage, '/Story'], [postPage, '/Carrousel']].forEach(([page, folder]) =>
    page.layers.forEach(b => sketch.export(b, {output: context.output + folder, formats: 'png', scales: '1', overwriting: true})));
  doc.close();
  coscript.setShouldKeepAround(false);
});
} catch (e) { console.log('ERROR ' + e + ' ' + (e.stack || '')); coscript.setShouldKeepAround(false); }
})();
