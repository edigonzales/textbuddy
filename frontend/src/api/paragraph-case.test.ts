import assert from "node:assert/strict";
import test from "node:test";
import { filterParagraphCase } from "./paragraph-case";

function finding(offset: number, word: string, ...replacements: string[]) {
  return { offset, length: word.length, ruleId: "DE_CASE", replacements, message: "", shortMessage: "" };
}

test("uses actual UTF-16 paragraph starts, skipping only horizontal whitespace", () => {
  const text = "🌱\n\n \t\u00a0Das Archiv prüft Das Dokument.\nDer Rat\n  Wir prüfen.";
  const starts = new Set([0, 3, 4, text.indexOf("Der")]);
  const middle = finding(text.lastIndexOf("Das"), "Das", "das");
  const afterHardBreak = finding(text.indexOf("Wir"), "Wir", "wir");
  const blocks = [
    finding(text.indexOf("Das"), "Das", "das"), middle,
    finding(text.indexOf("Der"), "Der", "der"), afterHardBreak,
  ];
  assert.deepEqual(filterParagraphCase(text, blocks, starts), [middle, afterHardBreak]);
});

test("only hides a single suggestion to lowercase the initial of a capitalised word", () => {
  const starts = new Set([0]);
  const correct = finding(0, "Über", "über");
  const keep = [
    { ...correct, ruleId: "OTHER" }, finding(0, "Über"), finding(0, "Über", "über", "übel"),
    finding(0, "Über", "übel"), finding(0, "Über uns", "über uns"),
  ];
  assert.deepEqual(filterParagraphCase("Über uns", [correct, ...keep], starts), keep);
  const upper = finding(0, "das", "Das");
  assert.deepEqual(filterParagraphCase("das", [upper], starts), [upper]);
});
