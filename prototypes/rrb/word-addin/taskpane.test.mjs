import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { fileURLToPath } from "node:url";
import JSZip from "../../../frontend/node_modules/jszip/lib/index.js";
import { chromium } from "../../../playwright/node_modules/playwright/index.mjs";

const fixture = new URL("../fixtures/rrb.docx", import.meta.url);
const dist = new URL("../../../build/rrb-word-addin/", import.meta.url);
const origin = "https://rrb-word.test/";

function installWordDouble(xml) {
  const namespace = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
  const document = new DOMParser().parseFromString(xml, "application/xml");
  const bodyElement = document.getElementsByTagNameNS(namespace, "body")[0];
  const paragraphs = Array.from(bodyElement.children)
    .filter(child => child.localName === "p")
    .map(child => Array.from(child.getElementsByTagNameNS(namespace, "t"), text => text.textContent).join(""));
  const state = { xml, text: paragraphs.join("\r"), calls: [] };
  window.wordTest = state;
  const collection = items => ({ items, load() {} });
  const wordDocument = {
    changeTrackingMode: "Off",
    load() {},
    body: {
      load() {},
      get text() { return state.text; },
      getOoxml: () => ({ value: state.xml }),
      getReviewedText: () => ({ value: state.text }),
      getComments: () => collection([]),
      paragraphs: collection(paragraphs.map(text => ({
        text,
        search: anchor => collection(text.includes(anchor) ? [{
          text: anchor,
          select: () => state.calls.push(["select", anchor]),
          insertComment: comment => state.calls.push(["comment", anchor, comment]),
          insertText: (replacement, location) => {
            state.calls.push(["revision", anchor, replacement, location, wordDocument.changeTrackingMode]);
          },
        }] : []),
      }))),
    },
  };
  window.Office = {
    onReady: async () => ({ host: "Word" }),
    context: { requirements: { isSetSupported: () => true } },
  };
  window.Word = { run: callback => callback({ document: wordDocument, sync: async () => {} }) };
  state.document = wordDocument;
}

test("Word task pane anchors edits in the shared DOCX and protects unsafe targets", async t => {
  const archive = await JSZip.loadAsync(await readFile(fixture));
  const documentXml = (await archive.file("word/document.xml").async("string")).replace(/^<\?xml[^>]*\?>\s*/, "");
  const flatPackage = `<pkg:package xmlns:pkg="http://schemas.microsoft.com/office/2006/xmlPackage">
    <pkg:part pkg:name="/word/document.xml"><pkg:xmlData>${documentXml}</pkg:xmlData></pkg:part>
  </pkg:package>`;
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
  await page.addInitScript(installWordDouble, flatPackage);

  const button = name => page.getByRole("button", { name, exact: true });
  const read = () => button("Prüftext lesen").click();
  const revision = button("Word-Revision einfügen");
  const status = text => page.getByRole("status").filter({ hasText: text }).waitFor();
  const calls = () => page.evaluate(() => window.wordTest.calls);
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
    assert.deepEqual(await calls(), [["select", "2021"], ["revision", "2021", "2022", "Replace", "TrackMineOnly"]]);
    assert.equal(await page.evaluate(() => window.wordTest.document.changeTrackingMode), "Off");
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
    for (const name of ["conflictIns", "customXmlConflictInsRangeStart"]) {
      await openFinding("klammer");
      await page.evaluate(name => {
        const conflict = `<w:p><w14:${name} xmlns:w14="http://schemas.microsoft.com/office/word/2010/wordml"/></w:p>`;
        window.wordTest.xml = window.wordTest.xml.replace("<w:body>", `<w:body>${conflict}`);
      }, name);
      await read();
      await status("Das Dokument enthält bereits Kommentare oder Revisionen.");
      assert.equal(await revision.isDisabled(), true);
      assert.deepEqual(await calls(), []);
    }
  });
});
