const fs = require("fs");
const path = require("path");
const { mathjax } = require("mathjax-full/js/mathjax.js");
const { TeX } = require("mathjax-full/js/input/tex.js");
const { SVG } = require("mathjax-full/js/output/svg.js");
const { liteAdaptor } = require("mathjax-full/js/adaptors/liteAdaptor.js");
const { RegisterHTMLHandler } = require("mathjax-full/js/handlers/html.js");
const { AllPackages } = require("mathjax-full/js/input/tex/AllPackages.js");

const adaptor = liteAdaptor();
RegisterHTMLHandler(adaptor);

const tex = new TeX({ packages: AllPackages });
const svg = new SVG({ fontCache: "local" });
const html = mathjax.document("", { InputJax: tex, OutputJax: svg });

const [specPath, outMetaPath] = process.argv.slice(2);
if (!specPath || !outMetaPath) {
  console.error("Usage: node render_batch.cjs <spec.json> <meta.json>");
  process.exit(1);
}

const specs = JSON.parse(fs.readFileSync(specPath, "utf8"));
const meta = {};

for (const item of specs) {
  const { key, tex: formula, display, color, svgPath } = item;
  const node = html.convert(formula, { display: Boolean(display) });
  let svgStr = adaptor.innerHTML(node);

  // Replace currentColor with explicit base hex color while preserving inner \color{...} overrides
  const hexColor = color || "#1C2230";
  svgStr = svgStr.replace(/currentColor/g, hexColor);
  if (!svgStr.includes("xmlns=")) {
    svgStr = svgStr.replace("<svg ", '<svg xmlns="http://www.w3.org/2000/svg" ');
  }

  const wMatch = svgStr.match(/\bwidth="([0-9.]+)ex"/);
  const hMatch = svgStr.match(/\bheight="([0-9.]+)ex"/);
  const wEx = wMatch ? parseFloat(wMatch[1]) : 1.0;
  const hEx = hMatch ? parseFloat(hMatch[1]) : 1.0;

  fs.mkdirSync(path.dirname(svgPath), { recursive: true });
  fs.writeFileSync(svgPath, svgStr, "utf8");
  meta[key] = { w_ex: wEx, h_ex: hEx, svg_path: svgPath };
}

fs.writeFileSync(outMetaPath, JSON.stringify(meta, null, 2), "utf8");
