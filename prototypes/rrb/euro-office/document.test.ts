import assert from "node:assert/strict";
import test from "node:test";
import { targetFor, type Snapshot } from "./document";

const snapshot: Snapshot = {
  paragraphs: [
    { index: 0, text: "Das 🌱" },
    { index: 1, text: "" },
    { index: 3, text: "Das\nFr.\u00a0123)" },
    { index: 4, text: "aaaba" },
  ],
  tables: 1, other: 0,
};

test("UTF-16 counts both halves of an emoji, empty paragraphs and manual breaks", () => {
  assert.deepEqual(targetFor(snapshot, { offset: 4, length: 2 }), { index: 0, fragment: "🌱" });
  assert.deepEqual(targetFor(snapshot, { offset: 8, length: 3 }), { index: 3, fragment: "Das" });
  assert.deepEqual(targetFor(snapshot, { offset: 12, length: 7 }), { index: 3, fragment: "Fr.\u00a0123" });
  assert.deepEqual(targetFor(snapshot, { offset: 19, length: 1 }), { index: 3, fragment: ")" });
});

test("empty, ambiguous, out-of-range and cross-paragraph findings need manual review", () => {
  for (const [offset, length] of [[0, 0], [21, 2], [22, 2], [50, 1], [4, 5], [6, 1], [7, 1]]) {
    assert.equal(targetFor(snapshot, { offset, length }), null);
  }
});
