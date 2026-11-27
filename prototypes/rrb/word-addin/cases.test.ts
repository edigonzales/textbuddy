import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { anchorStart, ManualReview, parseCases, uniqueParagraph } from "./cases.ts";

const caseTable = readFileSync(new URL("../cases.tsv", import.meta.url), "utf8");
const cases = parseCases(caseTable);
const brackets = cases.find(finding => finding.id === "klammer")!;
const year = cases.find(finding => finding.id === "jahr")!;

test("reserves noop for the unchanged DOCX run", () => {
  assert.throws(() => parseCases(caseTable.replace(/^klammer\t/m, "noop\t")), /Prüffalltabelle ist ungültig/);
});

test("finds the original paragraph and the anchor without normalizing whitespace", () => {
  const changed = brackets.paragraph.replace("\u00a0", " ");
  assert.equal(uniqueParagraph([changed, brackets.paragraph], text => text, brackets.paragraph), brackets.paragraph);
  assert.equal(brackets.paragraph.slice(anchorStart(brackets)), "BBl 2099 123).");
  assert.throws(() => uniqueParagraph([changed], text => text, brackets.paragraph), ManualReview);
});

test("resolves a repeated term by paragraph while rejecting ambiguous paragraphs and overlapping anchors", () => {
  assert.equal(uniqueParagraph(["Archivjahr 2021", year.paragraph], text => text, year.paragraph), year.paragraph);
  assert.throws(() => uniqueParagraph([year.paragraph, year.paragraph], text => text, year.paragraph), ManualReview);
  assert.throws(() => anchorStart({ ...year, paragraph: "AAAA", anchor: "AAA" }), ManualReview);
});

test("counts anchor positions in UTF-16", () => {
  assert.equal(anchorStart({ ...year, paragraph: "🧪 2021" }), 3);
});
