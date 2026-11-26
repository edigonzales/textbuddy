import caseTable from "../cases.tsv?raw";
import { ManualReview, parseCases, uniqueParagraph, type Finding } from "./cases.ts";
import { readDocumentXml, verifyOoxml } from "./ooxml.ts";

const findings = parseCases(caseTable);
const findingSelect = document.querySelector<HTMLSelectElement>("#finding")!;
const readButton = document.querySelector<HTMLButtonElement>("#check")!;
const selectButton = document.querySelector<HTMLButtonElement>("#select")!;
const commentButton = document.querySelector<HTMLButtonElement>("#comment")!;
const revisionButton = document.querySelector<HTMLButtonElement>("#revision")!;
const status = document.querySelector<HTMLElement>("#status")!;
const preview = document.querySelector<HTMLDetailsElement>("#document")!;
const previewText = document.querySelector<HTMLElement>("#text")!;

type Action = "read" | "select" | "comment" | "revision";
let snapshot: string | undefined;

for (const finding of findings) {
  findingSelect.add(new Option(finding.id, finding.id));
}

function enableButtons(available: boolean): void {
  findingSelect.disabled = !available;
  readButton.disabled = !available;
  for (const button of [selectButton, commentButton, revisionButton]) {
    button.disabled = !available || snapshot === undefined;
  }
}

function readState(body: WordBody) {
  body.load("text");
  const original = body.getReviewedText("Original");
  const current = body.getReviewedText("Current");
  const comments = body.getComments();
  comments.load("items");
  return { original, current, comments };
}

function verifyState(state: ReturnType<typeof readState>, text: string, expected?: string): void {
  if (expected !== undefined && text !== expected) {
    throw new ManualReview("Der Prüftext hat sich geändert. Lies ihn erneut ein.");
  }
  if (state.original.value !== state.current.value || state.comments.items.length) {
    throw new ManualReview("Das Dokument enthält bereits Kommentare oder Revisionen.");
  }
}

async function exactRange(context: WordContext, finding: Finding, action: Action) {
  const wordDocument = context.document;
  const { body } = wordDocument;
  const paragraphs = body.paragraphs;
  paragraphs.load("items/text");
  const initial = readState(body);
  await context.sync();
  const text = body.text;
  if (action === "read") {
    previewText.textContent = text;
    preview.hidden = false;
  }
  verifyState(initial, text, action === "read" ? undefined : snapshot);

  // Word im Web kann ein geschütztes Leerzeichen beim Lesen als schmales geschütztes Leerzeichen liefern.
  // Das DOCX muss weiterhin exakt mit dem vorgegebenen Absatz übereinstimmen.
  const paragraph = uniqueParagraph(
    paragraphs.items,
    item => item.text.replaceAll("\u00a0", "\u202f"),
    finding.paragraph.replaceAll("\u00a0", "\u202f"),
  );
  const replacingText = action === "revision" && finding.operation === "replace";
  const expectedBold = verifyOoxml(await readDocumentXml(), finding, replacingText);
  const matches = paragraph.search(finding.anchor, { matchCase: true });
  matches.load(replacingText ? "items/text,items/font/bold" : "items/text");
  const fresh = readState(body);
  if (action === "revision") {
    wordDocument.load("changeTrackingMode");
  }
  await context.sync();
  verifyState(fresh, body.text, text);
  if (matches.items.length !== 1 || matches.items[0].text !== finding.anchor) {
    throw new ManualReview("Word hat die exakte Fundstelle nicht eindeutig zurückgegeben.");
  }
  const range = matches.items[0];
  const bold = replacingText ? range.font.bold : undefined;
  if (replacingText && (typeof bold !== "boolean" || (expectedBold !== undefined && bold !== expectedBold))) {
    throw new ManualReview("Der Fettdruck der Fundstelle konnte nicht eindeutig bestätigt werden.");
  }
  return { text, range, bold: bold ?? undefined };
}

async function trackedEdit(context: WordContext, range: WordRange, finding: Finding, bold?: boolean): Promise<void> {
  const wordDocument = context.document;
  const previous = wordDocument.changeTrackingMode;
  try {
    if (previous === "Off") {
      wordDocument.changeTrackingMode = "TrackMineOnly";
    }
    const inserted = range.insertText(finding.replacement, finding.operation === "insertBefore" ? "Start" : "Replace");
    if (bold !== undefined) {
      inserted.font.bold = bold;
    }
    await context.sync();
  } finally {
    if (previous === "Off") {
      try {
        wordDocument.changeTrackingMode = previous;
        await context.sync();
      } catch {
        throw new ManualReview("Der frühere Überarbeitungsmodus konnte nicht wiederhergestellt werden. Prüfe den Modus in Word.");
      }
    }
  }
}

async function run(action: Action): Promise<void> {
  const finding = findings.find(item => item.id === findingSelect.value)!;
  enableButtons(false);
  try {
    await Word.run(async context => {
      const { text, range, bold } = await exactRange(context, finding, action);
      if (action === "read") {
        snapshot = text;
        status.textContent = `Fundstelle gefunden: «${finding.anchor}». ${finding.comment}`;
      } else if (action === "select") {
        range.select();
        await context.sync();
        status.textContent = "Fundstelle in Word ausgewählt.";
      } else if (action === "comment") {
        range.insertComment(finding.comment);
        await context.sync();
        snapshot = undefined;
        status.textContent = "Nativer Word-Kommentar eingefügt.";
      } else {
        await trackedEdit(context, range, finding, bold);
        snapshot = undefined;
        status.textContent = "Nachverfolgte Word-Änderung eingefügt.";
      }
    });
  } catch (error) {
    snapshot = undefined;
    status.textContent = error instanceof ManualReview ? `Manuelle Prüfung. ${error.message}`
      : "Die Word-Aktion konnte nicht bestätigt werden. Prüfe das Dokument vor einem erneuten Versuch.";
  } finally {
    enableButtons(true);
  }
}

findingSelect.addEventListener("change", () => {
  snapshot = undefined;
  status.textContent = "Lies den Prüftext für den ausgewählten Fall.";
  enableButtons(true);
});
readButton.addEventListener("click", () => void run("read"));
selectButton.addEventListener("click", () => void run("select"));
commentButton.addEventListener("click", () => void run("comment"));
revisionButton.addEventListener("click", () => void run("revision"));

if (typeof Office === "undefined") {
  status.textContent = "Office.js konnte nicht geladen werden.";
} else {
  void Office.onReady().then(({ host }) => {
    if (host !== "Word" || !Office.context.requirements.isSetSupported("WordApi", "1.4")) {
      status.textContent = "Öffne den Aufgabenbereich in Word mit Unterstützung für WordApi 1.4.";
      return;
    }
    status.textContent = "Word ist verbunden. Wähle einen Prüffall und lies den Prüftext.";
    enableButtons(true);
  }).catch(() => {
    status.textContent = "Die Verbindung mit Word ist fehlgeschlagen.";
  });
}
