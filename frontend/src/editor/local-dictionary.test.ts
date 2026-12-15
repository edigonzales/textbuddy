import assert from "node:assert/strict";
import test from "node:test";

import {
  filterCorrectionBlocksByDictionary,
  normalizeDictionaryWord,
} from "./local-dictionary";
import type { TextCorrectionBlock } from "../api/text-correction";

test("normalizeDictionaryWord trims and lowercases values", () => {
  assert.equal(normalizeDictionaryWord("  Teh  "), "teh");
});

test("filterCorrectionBlocksByDictionary hides known word matches and keeps other rules", () => {
  const original = "This is teh text  with space.";
  const blocks: TextCorrectionBlock[] = [
    {
      offset: 8,
      length: 3,
      message: "Possible spelling mistake found.",
      shortMessage: "Spelling",
      ruleId: "SPELLING",
      replacements: ["the"],
    },
    {
      offset: 16,
      length: 2,
      message: "Unnecessary whitespace found.",
      shortMessage: "Whitespace",
      ruleId: "WHITESPACE",
      replacements: [" "],
    },
  ];

  const visible = filterCorrectionBlocksByDictionary(original, blocks, new Set(["teh"]));
  assert.equal(visible.length, 1);
  assert.equal(visible[0], blocks[1]);
});
