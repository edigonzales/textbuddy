import assert from "node:assert/strict";
import test from "node:test";

import { dismissedAfterCorrectionCountChange } from "./workspace-shell";

test("manual dismissal survives the finding set and resets at zero to nonzero", () => {
  assert.equal(dismissedAfterCorrectionCountChange(true, 2, 2, "validate"), true);
  assert.equal(dismissedAfterCorrectionCountChange(true, 2, 0, "validate"), false);
  assert.equal(dismissedAfterCorrectionCountChange(true, 0, 3, "validate"), false);
});
