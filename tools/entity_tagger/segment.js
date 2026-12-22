// Adds ICU word segments to pages: node segment.js pages.json segments.json
// Intl.Segmenter uses the same ICU dictionary rules as Android's BreakIterator (IcuTextSegmenter in the app).
const fs = require("fs");
const [, , input, output] = process.argv;
const segmenter = new Intl.Segmenter("und", { granularity: "word" });
const result = {};
for (const page of JSON.parse(fs.readFileSync(input))) {
  const words = [];
  let start = 0;
  for (const { segment } of segmenter.segment(page.text)) {
    const end = start + [...segment].length; // code points, as Python counts
    if (segment.trim()) words.push([start, end]);
    start = end;
  }
  result[page.n] = words;
}
fs.writeFileSync(output, JSON.stringify(result));
console.log(`${Object.keys(result).length} pages, ICU ${process.versions.icu}`);
