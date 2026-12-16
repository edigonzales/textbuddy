import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import JSZip from "../../../frontend/node_modules/jszip/lib/index.js";
import { chromium, expect } from "../../../playwright/node_modules/@playwright/test/index.mjs";

function installEditor(xml) {
  const document = new DOMParser().parseFromString(xml, "application/xml");
  const body = document.getElementsByTagNameNS("*", "body")[0];
  const items = Array.from(body.children).filter(node => node.localName !== "sectPr").map(node =>
    node.localName === "p" ? { text: Array.from(node.getElementsByTagNameNS("*", "t"), t => t.textContent).join("") }
      : { type: "table" });
  const state = window.fixture = { items, selections: [], requests: [], status: 200,
    ranges: 1, blocks: [[88, 3], [275, 3], [287, 1], [410, 3]] };
  window.Api = { GetDocument: () => ({
    GetElementsCount: () => items.length,
    GetElement(index) {
      const item = items[index];
      return {
        GetClassType: () => item.type || "paragraph",
        GetText: options => {
          if (options.Numbering || options.NewLineSeparator !== "\n" || options.TabSymbol !== "\t") throw Error();
          return item.text + "\r\n";
        },
        Search: (fragment, exact) => exact && item.text.includes(fragment)
          ? Array.from({ length: state.ranges }, () => ({
            GetText: () => state.substitute ?? fragment,
            Select: () => state.selections.push([index, fragment]),
          })) : [],
      };
    },
  }) };
  window.Asc = { plugin: { callCommand(fn, close, recalculate, callback) {
    if (close || recalculate) throw Error();
    // The editor receives the command as source, without the panel's closures.
    callback(Function("return (" + fn.toString() + ")()")());
  } } };
  window.AscSimpleRequest = { createRequest({ url, method, headers, body, complete, error }) {
    const request = JSON.parse(body);
    state.requests.push({ url, method, headers, request });
    if (!state.status) return error();
    const blocks = state.blocks.map(([offset, length, ruleId = "TEST", replacements = []]) => ({
      offset, length, message: "Prüfen", shortMessage: "", ruleId, replacements,
    }));
    complete({ statusCode: 0, responseStatus: state.status, responseText: JSON.stringify({ original: request.text, blocks }) });
  } };
}

async function openPanel(t) {
  const [plugin, fixture] = await Promise.all(["../../../build/textbuddy.plugin", "../fixtures/rrb.docx"]
    .map(async path => JSZip.loadAsync(await readFile(new URL(path, import.meta.url)))));
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const page = await browser.newPage({ viewport: { width: 220, height: 540 } });
  await page.addInitScript(installEditor, await fixture.file("word/document.xml").async("string"));
  const origin = "https://textbuddy.test/";
  await page.route("**/*", async route => {
    const url = route.request().url();
    const file = url.startsWith(origin) && plugin.file(url.slice(origin.length));
    assert.ok(file, "All panel resources must be in the plugin");
    await route.fulfill({ body: file.name === "plugins.js" ? "" : await file.async("nodebuffer"),
      contentType: { html: "text/html", css: "text/css", js: "text/javascript", svg: "image/svg+xml" }[file.name.split(".").pop()] });
  });
  await page.goto(origin + "index.html");
  await page.evaluate(() => Asc.plugin.init());
  return page;
}

test("only the unpaired bracket remains visible in the RRB after Swiss spelling and paragraph checks", async t => {
  const page = await openPanel(t);
  await page.evaluate(() => {
    fixture.blocks = [[88, 3, "DE_CASE", ["das"]], [287, 1, "UNPAIRED_BRACKETS"], [410, 3, "DE_CASE", ["das"]]];
  });
  await page.locator("#check").click();
  await expect(page.getByRole("status")).toHaveText("1 Befund");
  await page.getByRole("button", { name: "Fundstelle zeigen" }).click();
  assert.deepEqual(await page.evaluate(() => fixture.selections), [[5, ")"]]);

  await page.evaluate(() => {
    fixture.items.splice(0, fixture.items.length, { text: "🌱" }, { text: "" }, { text: "Der Rat prüft\nDas Dokument." });
    fixture.blocks = [[4, 3, "DE_CASE", ["der"]], [18, 3, "DE_CASE", ["das"]]];
  });
  await page.locator("#check").click();
  await page.getByRole("button", { name: "Fundstelle zeigen" }).click();
  assert.deepEqual(await page.evaluate(() => fixture.selections), [[5, ")"], [2, "Das"]]);
});

test("checks the RRB on demand, reveals exact occurrences and invalidates stale findings", async t => {
  const page = await openPanel(t);
  const check = page.locator("#check");
  const buttons = page.locator("li button");
  assert.equal(await page.evaluate(() => fixture.requests.length), 0);
  await check.click();
  await expect(page.locator("#scope")).toHaveText("13 Absätze · 564 Zeichen · 1 Tabelle ausgelassen");
  await expect(buttons).toHaveCount(4);
  const { requests, items } = await page.evaluate(() => fixture);
  const text = items.slice(0, 13).map(item => item.text).join("\n");
  assert.ok(text.includes("Fr.\u00a0120.00"));
  assert.deepEqual(requests, [{
    url: "http://127.0.0.1:8080/api/text-correction", method: "POST", headers: { "Content-Type": "application/json" },
    request: { text, language: "de-CH" },
  }]);
  for (const button of await buttons.all()) await button.click();
  const expected = [[3, "Das"], [5, "BBl"], [5, ")"], [9, "Das"]];
  assert.deepEqual(await page.evaluate(() => fixture.selections), expected);
  await page.evaluate(() => { fixture.items[8].text += "."; });
  await buttons.first().click();
  await expect(page.getByRole("status")).toContainText("Dokument geändert");
  await expect(buttons).toHaveCount(0);
  await check.click();
  assert.equal(await page.evaluate(() => fixture.requests[1].request.text.length), 565);
  await page.evaluate(() => { fixture.items.unshift(fixture.items.pop()); });
  await buttons.first().click();
  await expect(page.getByRole("status")).toContainText("Dokument geändert");
  assert.deepEqual(await page.evaluate(() => fixture.selections), expected);
});

test("keeps whitespace, refuses uncertain selections and distinguishes transport failures", async t => {
  const page = await openPanel(t);
  const check = page.locator("#check");
  const status = page.getByRole("status");
  await page.evaluate(() => {
    fixture.items.splice(0, fixture.items.length, { text: "🌱 \n" }, { type: "other" }, { text: "" }, { text: "Fr.\tTest" });
    fixture.blocks = [[6, 2], [10, 4], [1, 0]];
  });
  await check.click();
  await expect(status).toContainText("Ungültige Antwort");
  await page.evaluate(() => { fixture.blocks = [[6, 2], [10, 4], [4, 3]]; });
  await check.click();
  assert.equal(await page.evaluate(() => fixture.requests[1].request.text), "🌱 \n\n\nFr.\tTest");
  const buttons = page.locator("li button");
  await expect(buttons.nth(2)).toBeDisabled();
  await page.evaluate(() => { fixture.ranges = 2; });
  await buttons.first().click();
  await page.evaluate(() => { fixture.ranges = 1; fixture.substitute = "Mismatch"; });
  await buttons.nth(1).click();
  await expect(buttons).toHaveText(Array(3).fill("Manuell prüfen"));
  assert.deepEqual(await page.evaluate(() => fixture.selections), []);
  for (const [code, message] of [[400, "Text zu lang"], [0, "nicht erreichbar"], [200, "Keine Befunde"]]) {
    await page.evaluate(value => { fixture.status = value; fixture.blocks = []; }, code);
    await check.click();
    await expect(status).toContainText(message);
    await expect(buttons).toHaveCount(0);
  }
});
