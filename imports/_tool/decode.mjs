import { readFileSync, writeFileSync } from "node:fs";
import { Decompress } from "fzstd";

const src = process.argv[2];
const dst = process.argv[3];

const buf = new Uint8Array(readFileSync(src));
const chunks = [];
let total = 0;
const dec = new Decompress((chunk) => {
  chunks.push(chunk);
  total += chunk.length;
});
dec.push(buf, true);

const out = new Uint8Array(total);
let off = 0;
for (const c of chunks) { out.set(c, off); off += c.length; }
writeFileSync(dst, out);

const text = Buffer.from(out).toString("utf8");
const lines = text.split("\n").filter((l) => l.trim().length > 0);
console.log("compressed bytes:", buf.length);
console.log("decompressed bytes:", out.length);
console.log("lines:", lines.length);
console.log("first line:", lines[0].slice(0, 600));
console.log("last line:", lines[lines.length - 1].slice(0, 400));
