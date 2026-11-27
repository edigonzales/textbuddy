import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";
import JSZip from "../../../frontend/node_modules/jszip/lib/index.js";
import { chromium } from "../../../playwright/node_modules/playwright/index.mjs";

const fixture = new URL("../fixtures/rrb.docx", import.meta.url);
const dist = new URL("../../../build/rrb-word-addin/", import.meta.url);
const origin = "https://rrb-word.test/";

function installWordDouble({ xml, encodedArchive }) {
  const namespace = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  const document = new DOMParser().parseFromString(xml, "application/xml");
  const bodyElement = document.getElementsByTagNameNS(namespace, "body")[0];
  const paragraphs = Array.from(bodyElement.children)
    .filter(child => child.localName === "p")
    .map(child => Array.from(child.getElementsByTagNameNS(namespace, "t"), text => text.textContent)
      .join("").replaceAll("\u00a0", "\u202f"));
  const state = { text: paragraphs.join("\r"), calls: [], files: [], failingSlice: -1, fileDelay: 0, yearBold: true };
  state.useArchive = base64 => { state.bytes = Uint8Array.from(atob(base64), character => character.charCodeAt(0)); };
  state.useArchive(encodedArchive);
  window.wordTest = state;
  const collection = items => ({ items, load() {} });
  const wordDocument = {
    changeTrackingMode: "Off",
    load() {},
    body: {
      load() {},
      get text() { return state.text; },
      getReviewedText: () => ({ value: state.text }),
      getComments: () => collection([]),
      paragraphs: collection(paragraphs.map(text => ({
        text,
        search: anchor => collection(text.includes(anchor) ? [{
          text: anchor,
          font: { bold: anchor === "2021" && state.yearBold },
          select: () => state.calls.push(["select", anchor]),
          insertComment: comment => state.calls.push(["comment", anchor, comment]),
          insertText: (replacement, location) => {
            state.calls.push(["revision", anchor, replacement, location, wordDocument.changeTrackingMode]);
            return { font: { set bold(value) { state.calls.push(["bold", replacement, value]); } } };
          },
        }] : []),
      }))),
    },
  };
  window.Office = {
    onReady: async () => ({ host: "Word" }),
    context: {
      requirements: { isSetSupported: () => true },
      document: {
        getFileAsync(type, _options, callback) {
          if (type !== "compressed") {
            callback({ status: "failed" });
            return;
          }
          const middle = Math.floor(state.bytes.length / 2);
          const slices = [state.bytes.slice(0, middle), state.bytes.slice(middle)];
          const access = { slices: [], closed: false };
          state.files.push(access);
          const deliver = () => callback({
            status: "succeeded",
            value: {
              size: state.bytes.length,
              sliceCount: slices.length,
              getSliceAsync(index, done) {
                access.slices.push(index);
                done(index === state.failingSlice
                  ? { status: "failed" }
                  : { status: "succeeded", value: { data: Array.from(slices[index]) } });
              },
              closeAsync(done) {
                access.closed = true;
                done({ status: "succeeded" });
              },
            },
          });
          if (state.fileDelay) {
            setTimeout(deliver, state.fileDelay);
          } else {
            deliver();
          }
        },
      },
    },
  };
  window.Word = { run: callback => callback({ document: wordDocument, sync: async () => {} }) };
  state.document = wordDocument;
}

test("Word task pane anchors edits in the shared DOCX and protects unsafe targets", async t => {
  const fixtureBytes = await readFile(fixture);
  const archive = await JSZip.loadAsync(fixtureBytes);
  const documentXml = await archive.file("word/document.xml").async("string");
  const conflictArchives = new Map();
  for (const name of ["conflictIns", "customXmlConflictInsRangeStart"]) {
    const marker = `<w:p><w14:${name} xmlns:w14="http://schemas.microsoft.com/office/word/2010/wordml"/></w:p>`;
    archive.file("word/document.xml", documentXml.replace("<w:body>", `<w:body>${marker}`));
    conflictArchives.set(name, await archive.generateAsync({ type: "base64" }));
  }
  archive.file("word/document.xml", documentXml.replace("Fr.\u00a0120.00", "Fr.\u202f120.00"));
  const narrowSpaceArchive = await archive.generateAsync({ type: "base64" });
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const page = await browser.newPage();
  page.setDefaultTimeout(5000);
  await page.route(`${origin}**`, route => {
    const pathname = new URL(route.request().url()).pathname;
    const asset = pathname === "/" ? "index.html" : pathname.slice(1);
    return route.fulfill({ path: fileURLToPath(new URL(asset, dist)) });
  });
  await page.route("https://appsforoffice.microsoft.com/**", route => {
    return route.fulfill({ contentType: "application/javascript", body: "" });
  });
  await page.addInitScript(installWordDouble, { xml: documentXml, encodedArchive: fixtureBytes.toString("base64") });

  const button = name => page.getByRole("button", { name, exact: true });
  const read = () => button("Prüftext lesen").click();
  const revision = button("Word-Revision einfügen");
  const status = text => page.getByRole("status").filter({ hasText: text }).waitFor();
  const calls = () => page.evaluate(() => window.wordTest.calls);
  const files = () => page.evaluate(() => window.wordTest.files);
  async function openFinding(id) {
    await page.goto(origin);
    await page.getByLabel("RRB-Prüffall").selectOption(id);
  }

  await t.test("selects and replaces the correct year across identically formatted runs", async () => {
    await openFinding("jahr");
    await read();
    await status("Fundstelle gefunden");
    await button("Fundstelle zeigen").click();
    await status("Fundstelle in Word ausgewählt.");
    await revision.click();
    await status("Nachverfolgte Word-Änderung eingefügt.");
    assert.deepEqual(await calls(), [
      ["select", "2021"], ["revision", "2021", "2022", "Replace", "TrackMineOnly"], ["bold", "2022", true],
    ]);
    assert.equal(await page.evaluate(() => window.wordTest.document.changeTrackingMode), "Off");
    assert.deepEqual(await files(), Array.from({ length: 3 }, () => ({ slices: [0, 1], closed: true })));
  });

  await t.test("uses the verified bracket anchor for insertion and comment", async () => {
    await openFinding("klammer");
    await read();
    await status("Fundstelle gefunden");
    await revision.click();
    await status("Nachverfolgte Word-Änderung eingefügt.");
    assert.deepEqual(await calls(), [["revision", "BBl 2099 123", "(", "Start", "TrackMineOnly"]]);

    await openFinding("klammer");
    await read();
    await status("Fundstelle gefunden");
    await button("Word-Kommentar einfügen").click();
    await status("Nativer Word-Kommentar eingefügt.");
    assert.deepEqual(await calls(), [["comment", "BBl 2099 123", "Beim Musterbeleg fehlt die öffnende Klammer."]]);
  });

  await t.test("refuses a replacement when the live font disagrees with the DOCX", async () => {
    await openFinding("jahr");
    await read();
    await status("Fundstelle gefunden");
    await page.evaluate(() => { window.wordTest.yearBold = false; });
    await revision.click();
    await status("Der Fettdruck der Fundstelle konnte nicht eindeutig bestätigt werden.");
    assert.deepEqual(await calls(), []);
  });

  await t.test("refuses ambiguous, mixed-format, missing and stale targets", async () => {
    for (const [id, message] of [
      ["mehrdeutig", "kommt mehrfach vor"],
      ["format", "unterschiedlich formatierte Textsegmente"],
      ["veraltet", "fehlt oder wurde geändert"],
    ]) {
      await openFinding(id);
      await read();
      await status(message);
      assert.equal(await revision.isDisabled(), true);
      assert.deepEqual(await calls(), []);
    }
    await openFinding("klammer");
    await read();
    await status("Fundstelle gefunden");
    await page.evaluate(() => { window.wordTest.text += "Bearbeiteter Prüftext."; });
    await revision.click();
    await status("Der Prüftext hat sich geändert.");
    assert.deepEqual(await calls(), []);
  });

  await t.test("refuses Office 2010 conflict revisions and range markers", async () => {
    for (const encodedArchive of conflictArchives.values()) {
      await openFinding("klammer");
      await page.evaluate(encoded => window.wordTest.useArchive(encoded), encodedArchive);
      await read();
      await status("Das Dokument enthält bereits Kommentare oder Revisionen.");
      assert.equal(await revision.isDisabled(), true);
      assert.deepEqual(await calls(), []);
    }
  });

  await t.test("rechecks the archive before writing even when the live text is unchanged", async () => {
    await openFinding("klammer");
    await read();
    await status("Fundstelle gefunden");
    await page.evaluate(encoded => window.wordTest.useArchive(encoded), conflictArchives.get("conflictIns"));
    await revision.click();
    await status("Das Dokument enthält bereits Kommentare oder Revisionen.");
    assert.deepEqual(await calls(), []);
    assert.deepEqual(await files(), Array.from({ length: 2 }, () => ({ slices: [0, 1], closed: true })));
  });

  await t.test("rejects a narrow no-break space in the archive despite matching live Word text", async () => {
    await openFinding("klammer");
    await read();
    await status("Fundstelle gefunden");
    assert.ok((await page.locator("#text").textContent()).includes("Fr.\u202f120.00"));
    await page.evaluate(encoded => window.wordTest.useArchive(encoded), narrowSpaceArchive);
    await revision.click();
    await status("Der erwartete Absatz fehlt oder wurde geändert.");
    assert.deepEqual(await calls(), []);
  });

  await t.test("closes the DOCX handle even when reading a slice fails", async () => {
    await openFinding("klammer");
    await page.evaluate(() => { window.wordTest.failingSlice = 1; });
    await read();
    await status("Die DOCX-Struktur konnte nicht geprüft werden.");
    assert.deepEqual(await files(), [{ slices: [0, 1], closed: true }]);
    assert.equal(await revision.isDisabled(), true);
    assert.deepEqual(await calls(), []);
  });

  await t.test("times out opening a DOCX and closes a late handle without reading it", async () => {
    await page.clock.install();
    await openFinding("klammer");
    await page.evaluate(() => { window.wordTest.fileDelay = 20_000; });
    await read();
    await page.waitForFunction(() => window.wordTest.files.length === 1);
    await page.clock.runFor(10_001);
    await status("Die DOCX-Struktur konnte nicht geprüft werden.");
    assert.equal(await button("Prüftext lesen").isEnabled(), true);
    assert.equal(await revision.isDisabled(), true);
    assert.deepEqual(await files(), [{ slices: [], closed: false }]);
    await page.clock.runFor(10_001);
    assert.deepEqual(await files(), [{ slices: [], closed: true }]);
    assert.deepEqual(await calls(), []);
  });
});
