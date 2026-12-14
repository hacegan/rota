// Dev-only (P28). Usage: node make-gif.cjs <framesDir> <out.gif> <scale 1|2>
// Reads the PNG frames in name order (written by e2e/tests/demo.spec.ts), quantizes each to its own
// 256-colour palette and writes one looping GIF. Scale 2 halves width and height (2x2 box average).
"use strict";
const fs = require("node:fs");
const path = require("node:path");
const UPNG = require("upng-js");
const { GIFEncoder, quantize, applyPalette } = require("gifenc");

const [framesDir, outFile, scaleArg] = process.argv.slice(2);
const scale = Number(scaleArg || "1");
if (!framesDir || !outFile || (scale !== 1 && scale !== 2)) {
  console.error("usage: node make-gif.cjs <framesDir> <out.gif> <scale 1|2>");
  process.exit(2);
}

const names = fs.readdirSync(framesDir).filter((n) => n.endsWith(".png")).sort();
if (names.length < 2) {
  console.error(`need at least 2 frames in ${framesDir}, found ${names.length}`);
  process.exit(1);
}

function halve(rgba, width, height) {
  const w = Math.floor(width / 2);
  const h = Math.floor(height / 2);
  const out = new Uint8Array(w * h * 4);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      for (let c = 0; c < 4; c++) {
        const i = (2 * y * width + 2 * x) * 4 + c;
        const sum = rgba[i] + rgba[i + 4] + rgba[i + width * 4] + rgba[i + width * 4 + 4];
        out[(y * w + x) * 4 + c] = Math.round(sum / 4);
      }
    }
  }
  return { rgba: out, width: w, height: h };
}

const gif = GIFEncoder();
let size = null;
names.forEach((name, index) => {
  const buf = fs.readFileSync(path.join(framesDir, name));
  const png = UPNG.decode(buf.buffer.slice(buf.byteOffset, buf.byteOffset + buf.byteLength));
  let frame = { rgba: new Uint8Array(UPNG.toRGBA8(png)[0]), width: png.width, height: png.height };
  if (scale === 2) frame = halve(frame.rgba, frame.width, frame.height);
  if (size && (size.width !== frame.width || size.height !== frame.height)) {
    console.error(`${name} is ${frame.width}x${frame.height}, expected ${size.width}x${size.height}`);
    process.exit(1);
  }
  size = { width: frame.width, height: frame.height };
  const palette = quantize(frame.rgba, 256);
  const indexed = applyPalette(frame.rgba, palette);
  // Hold the first and the last frame longer, so the result can be read.
  const delay = index === 0 ? 1500 : index === names.length - 1 ? 4000 : 2000;
  gif.writeFrame(indexed, frame.width, frame.height, { palette, delay, repeat: 0 });
});
gif.finish();
fs.writeFileSync(outFile, Buffer.from(gif.bytes()));
console.log(`${outFile}: ${names.length} frames, ${size.width}x${size.height}, ${fs.statSync(outFile).size} bytes`);
