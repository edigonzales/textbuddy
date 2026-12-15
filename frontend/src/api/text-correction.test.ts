import assert from "node:assert/strict";
import test from "node:test";
import { checkText, CorrectionError } from "./text-correction";

const request = { text: " \n🌱\u00a0teh.", language: "de-CH" };
const block = {
  offset: 5, length: 3, message: "Schreibweise", shortMessage: "", ruleId: "TEST", replacements: ["the"],
};

test("sends the original text and accepts whole UTF-16 characters and insertions", async () => {
  const blocks = [
    { ...block, offset: 2, length: 2, replacements: [""] },
    block,
    { ...block, offset: request.text.length, length: 0 },
  ];
  const { signal } = new AbortController();
  const result = await checkText(request, async (path, init) => {
    assert.equal(path, "/api/text-correction");
    assert.equal(init.method, "POST");
    assert.equal(init.headers["Content-Type"], "application/json");
    assert.deepEqual(JSON.parse(init.body), request);
    assert.equal(init.signal, signal);
    return Response.json({ original: request.text, blocks });
  }, signal);
  assert.deepEqual(result, blocks);
});

test("rejects the entire response on stale text, malformed blocks or invalid UTF-16 boundaries", async () => {
  const invalidBlocks = [
    null, { ...block, message: 2 }, { ...block, replacements: [null] }, { ...block, length: -1 },
    { ...block, offset: -1 }, { ...block, offset: 2.5 }, { ...block, length: 0.5 },
    { ...block, offset: 3 }, { ...block, offset: 2, length: 1 }, { ...block, length: 5 },
  ];
  for (const payload of [
    null, { original: request.text.trim(), blocks: [] }, { original: request.text, blocks: {} },
    ...invalidBlocks.map(bad => ({ original: request.text, blocks: [block, bad] })),
  ]) {
    await assert.rejects(checkText(request, async () => Response.json(payload)), CorrectionError);
  }
});

test("exposes only the status on HTTP, network and JSON errors", async () => {
  for (const status of [0, 200, 400, 401, 403, 500]) {
    await assert.rejects(checkText(request, async () => {
      if (!status) throw new Error("synthetic transport detail");
      return new Response("synthetic response detail", { status });
    }), (error: unknown) => error instanceof CorrectionError && error.status === status
      && !String(error).includes("synthetic"));
  }
});

test("honours cancellation before sending and while the transport is in flight", async () => {
  const controller = new AbortController();
  let calls = 0;
  const check = () => checkText(request, async () => {
    calls++;
    controller.abort();
    return Response.json({ original: request.text, blocks: [block] });
  }, controller.signal);
  await assert.rejects(check(), { name: "AbortError" });
  await assert.rejects(check(), { name: "AbortError" });
  assert.equal(calls, 1);
});
