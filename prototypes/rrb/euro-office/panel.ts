import { filterParagraphCase } from "../../../frontend/src/api/paragraph-case";
import {
  checkText, CorrectionError, type CorrectionTransport, type TextCorrectionBlock,
} from "../../../frontend/src/api/text-correction";
import { readDocument, reveal, targetFor, type Snapshot, type Target } from "./document";

declare const AscSimpleRequest: {
  createRequest(options: {
    url: string; method: string; headers: Record<string, string>; body: string; timeout: number;
    complete(response: { responseStatus: number; responseText: string }): void;
    error(): void;
  }): void;
};

const check = document.querySelector<HTMLButtonElement>("#check")!;
const status = document.querySelector<HTMLElement>("#status")!;
const scope = document.querySelector<HTMLElement>("#scope")!;
const findings = document.querySelector<HTMLOListElement>("#findings")!;

const transport: CorrectionTransport = (path, init) =>
  new Promise((resolve, reject) => {
    AscSimpleRequest.createRequest({
      url: "http://127.0.0.1:8080" + path,
      method: init.method,
      headers: init.headers,
      body: init.body,
      timeout: 30000,
      // Even HTTP 400 arrives via complete. statusCode is the native transport result.
      complete: e => resolve({ status: e.responseStatus, json: async () => JSON.parse(e.responseText) }),
      error: reject,
    });
  });

function announce(message: string, warning = false): void {
  status.textContent = message;
  status.classList.toggle("warning", warning);
}

function busy(value: boolean): void {
  check.disabled = value;
  findings.inert = value;
}

async function navigate(snapshot: Snapshot, target: Target, button: HTMLButtonElement): Promise<void> {
  if (check.disabled) return;
  busy(true);
  try {
    const result = await reveal(snapshot, target);
    if (result === "stale") {
      findings.replaceChildren();
      scope.textContent = "";
      announce("Dokument geändert. Bitte erneut prüfen.", true);
    } else if (result === "manual") {
      button.textContent = "Manuell prüfen";
      button.disabled = true;
    }
  } catch {
    announce("Fundstelle konnte nicht angezeigt werden. Bitte erneut prüfen.", true);
  } finally {
    busy(false);
  }
}

function finding(snapshot: Snapshot, text: string, block: TextCorrectionBlock, index: number): HTMLLIElement {
  const item = document.createElement("li");
  const heading = document.createElement("strong");
  heading.id = "finding-" + index;
  const badge = document.createElement("span");
  badge.textContent = String(index + 1);
  heading.append(badge, text.slice(block.offset, block.offset + block.length) || "Einfügung");
  const message = document.createElement("p");
  message.textContent = block.message || block.shortMessage;
  const button = document.createElement("button");
  button.setAttribute("aria-describedby", heading.id);
  const target = targetFor(snapshot, block);
  button.textContent = target ? "Fundstelle zeigen" : "Manuell prüfen";
  button.disabled = !target;
  if (target) button.onclick = () => void navigate(snapshot, target, button);
  item.append(heading, message, button);
  return item;
}

check.onclick = async () => {
  busy(true);
  findings.replaceChildren();
  scope.textContent = "";
  announce("Prüfung läuft …");
  try {
    const snapshot = await readDocument();
    const { paragraphs, tables, other } = snapshot;
    const text = paragraphs.map(p => p.text).join("\n");
    scope.textContent = [
      paragraphs.length === 1 ? "1 Absatz" : paragraphs.length + " Absätze",
      text.length + " Zeichen",
      tables ? (tables === 1 ? "1 Tabelle" : tables + " Tabellen") + " ausgelassen" : "",
      other ? other + " weitere Elemente ausgelassen" : "",
    ].filter(Boolean).join(" · ");
    if (!text.trim()) return announce("Kein prüfbarer Haupttext.");
    const results = await checkText({ text, language: "de-CH" }, transport);
    const starts = new Set<number>();
    let offset = 0;
    for (const paragraph of paragraphs) {
      starts.add(offset);
      offset += paragraph.text.length + 1;
    }
    const blocks = filterParagraphCase(text, results, starts);
    findings.replaceChildren(...blocks.map((block, index) => finding(snapshot, text, block, index)));
    announce(blocks.length === 0 ? "Keine Befunde" : blocks.length === 1 ? "1 Befund" : blocks.length + " Befunde");
  } catch (error) {
    if (!(error instanceof CorrectionError)) announce("Dokument konnte nicht gelesen werden.", true);
    else if (error.status === 400) announce("Text zu lang. Bitte eine kürzere Kopie prüfen.", true);
    else if (error.status === 200) announce("Ungültige Antwort. Bitte erneut prüfen.", true);
    else announce("Textbuddy ist nicht erreichbar. Bitte den lokalen Server prüfen.", true);
  } finally {
    busy(false);
  }
};

Asc.plugin.init = () => {
  if (typeof AscSimpleRequest === "undefined" || !AscSimpleRequest.createRequest) {
    announce("Diese Euro-Office-Version unterstützt den lokalen Zugriff nicht.", true);
    return;
  }
  check.disabled = false;
  announce("Bereit");
};
