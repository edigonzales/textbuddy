import type { Editor } from "@tiptap/core";

import { apiFetch, exceedsTextLimit, isApiLocked } from "./api-fetch";
import { plainTextRangeToDocumentRange, setAdvisorMark } from "./correction-mark-extension";
import { dispatchWorkspaceBusy } from "./events";
import { extractErrorMessage } from "./http-error";
import { getPlainText } from "./plain-text";
import type { ReviewController } from "./review-controller";
import type { RewriteDiffSegment } from "./types";
import { t } from "./ui-i18n";

export interface AdvisorDocument {
  name: string; title: string; summary: string; source: string; documentUrl: string; ruleCount: number;
}

export interface AdvisorFinding {
  documentTitle: string; ruleId: string; ruleTitle: string;
  page: number | null; message: string; matchedText: string; excerpt: string;
  replacement: string | null; referenceUrl: string | null; start: number; end: number;
}

export type AdvisorSseEvent =
  | { event: "validation"; data: AdvisorFinding }
  | { event: "progress"; data: { checked: number; total: number } }
  | { event: "complete"; data: { incomplete: boolean } }
  | { event: "error"; data: { message?: string } };

interface FindingState extends AdvisorFinding { selected: boolean; }

export function parseAdvisorSseBlock(block: string): AdvisorSseEvent | null {
  let eventName = "message";
  const data: string[] = [];
  block.split(/\r?\n/).forEach((line) => {
    if (line.startsWith("event:")) eventName = line.slice(6).trim();
    if (line.startsWith("data:")) data.push(line.slice(5).trimStart());
  });
  if (!["validation", "progress", "complete", "error"].includes(eventName)) return null;
  return { event: eventName, data: JSON.parse(data.join("\n")) } as AdvisorSseEvent;
}

export async function consumeAdvisorSse(
  stream: ReadableStream<Uint8Array>,
  onEvent: (event: AdvisorSseEvent) => void,
): Promise<void> {
  const reader = stream.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  try {
    while (true) {
      const { value, done } = await reader.read();
      buffer += decoder.decode(value, { stream: !done });
      const blocks = buffer.split(/\r?\n\r?\n/);
      buffer = blocks.pop() ?? "";
      blocks.forEach((block) => {
        const event = parseAdvisorSseBlock(block);
        if (event) onEvent(event);
      });
      if (done) break;
    }
  } finally {
    reader.releaseLock();
  }
}

export function mountAdvisor(editor: Editor, root: HTMLElement, review: ReviewController): void {
  const panel = root.querySelector<HTMLElement>("[data-advisor-panel]")!;
  const options = root.querySelector<HTMLElement>("[data-advisor-options]")!;
  const bjd = root.querySelector<HTMLInputElement>("input[name=advisor-mode][value=bjd]")!;
  const profiles = root.querySelector<HTMLElement>("[data-advisor-bjd]")!;
  const demo = root.querySelector<HTMLElement>("[data-advisor-demo]")!;
  const documentsElement = root.querySelector<HTMLElement>("[data-advisor-documents]")!;
  const status = root.querySelector<HTMLElement>("[data-advisor-status]")!;
  const findingsElement = root.querySelector<HTMLElement>("[data-advisor-findings]")!;
  const startButton = root.querySelector<HTMLButtonElement>("[data-advisor-start]")!;
  const cancelButton = root.querySelector<HTMLButtonElement>("[data-advisor-cancel]")!;
  const reloadButton = root.querySelector<HTMLButtonElement>("[data-advisor-reload]")!;
  const previewButton = root.querySelector<HTMLButtonElement>("[data-advisor-preview]")!;
  if (!panel || !options || !bjd || !profiles || !demo || !documentsElement || !status || !findingsElement || !startButton
      || !cancelButton || !reloadButton || !previewButton) return;

  function selected(group: HTMLElement): string[] {
    return Array.from(group.querySelectorAll<HTMLInputElement>("input:checked"), (input) => input.value);
  }

  let loadingDocuments = false;
  let findings: FindingState[] = [];
  let originalText: string | null = null;
  let activeController: AbortController | null = null;

  function setStatus(message: string, error = false): void {
    status.textContent = message;
    status.setAttribute("role", error ? "alert" : "status");
    status.setAttribute("aria-live", error ? "assertive" : "polite");
  }

  function setBusy(busy: boolean): void {
    startButton.hidden = busy;
    cancelButton.hidden = !busy;
    reloadButton.disabled = busy;
    if (busy) dispatchWorkspaceBusy(root, true, "editor", "advisor");
  }

  function overlapsSelection(finding: AdvisorFinding): boolean {
    return findings.some((other) => other !== finding && other.selected
      && finding.start < other.end && other.start < finding.end);
  }

  function syncActions(): void {
    const locked = isApiLocked(root) || root.dataset.workspaceBusy === "true";
    const text = getPlainText(editor);
    const docs = selected(documentsElement);
    options.querySelectorAll<HTMLInputElement>("input").forEach((input) => {
      input.disabled = activeController !== null || (documentsElement.contains(input) && !input.checked && docs.length >= 5);
    });
    startButton.disabled = locked || (!bjd.checked && docs.length === 0) || activeController !== null
      || exceedsTextLimit(root, text) || !text.trim();
    previewButton.hidden = findings.length === 0;
    previewButton.disabled = locked || !findings.some((finding) => finding.selected);
  }

  function clearFindingState(message = ""): void {
    findings = [];
    originalText = null;
    findingsElement.replaceChildren();
    previewButton.hidden = true;
    setAdvisorMark(editor, null);
    setStatus(message);
    syncActions();
  }

  function focusFinding(finding: FindingState): void {
    if (originalText !== getPlainText(editor)
      || originalText.slice(finding.start, finding.end) !== finding.matchedText) return;
    const range = plainTextRangeToDocumentRange(editor.state.doc, finding.start, finding.end - finding.start);
    if (!range) return;
    setAdvisorMark(editor, range);
    editor.chain().focus().setTextSelection(range).run();
  }

  function renderFindings(): void {
    findingsElement.replaceChildren(...findings.map((finding, index) => {
      const item = document.createElement("article");
      const focus = document.createElement("button");
      const badge = document.createElement("span");
      const fragment = document.createElement("code");
      const title = document.createElement("h4");
      const meta = document.createElement("p");
      const excerpt = document.createElement("p");
      const message = document.createElement("p");
      const replacement = document.createElement("p");
      const decision = document.createElement("button");
      item.className = "advisor-finding";
      item.dataset.testid = "advisor-finding";
      item.setAttribute("role", "listitem");
      focus.type = "button";
      focus.className = "advisor-finding-focus";
      focus.dataset.testid = "advisor-finding-focus";
      focus.addEventListener("click", () => focusFinding(finding));
      badge.className = "problem-index";
      badge.textContent = t("advisor.finding.badge", { index: index + 1 });
      fragment.className = "problem-fragment";
      fragment.textContent = finding.matchedText;
      focus.append(badge, fragment);
      title.textContent = finding.ruleTitle;
      meta.className = "advisor-finding-meta";
      const location = finding.page == null ? finding.ruleId : t("advisor.finding.page", { page: finding.page });
      meta.textContent = `${finding.documentTitle} · ${location}`;
      excerpt.className = "advisor-finding-excerpt";
      excerpt.dataset.testid = "advisor-finding-excerpt";
      excerpt.textContent = finding.excerpt;
      message.className = "advisor-finding-message";
      message.textContent = finding.message;
      replacement.className = "advisor-finding-replacement";
      replacement.hidden = finding.replacement === null;
      replacement.textContent = finding.replacement === "" ? t("advisor.finding.delete") : finding.replacement;
      item.append(focus, title, meta, excerpt, message, replacement);
      if (finding.referenceUrl) item.append(pdfLink(finding.referenceUrl));
      decision.type = "button";
      decision.className = "advisor-decision";
      decision.dataset.testid = "advisor-decision";
      const overlaps = finding.replacement !== null && overlapsSelection(finding);
      decision.disabled = finding.replacement === null || overlaps;
      decision.setAttribute("aria-pressed", String(finding.selected));
      decision.textContent = t(finding.replacement === null ? "advisor.finding.noReplacement"
        : overlaps ? "advisor.finding.overlap" : finding.selected ? "advisor.finding.fix" : "advisor.finding.skip");
      decision.addEventListener("click", () => {
        finding.selected = !finding.selected;
        renderFindings();
        findingsElement.querySelectorAll<HTMLButtonElement>("[data-testid='advisor-decision']")[index]?.focus();
      });
      item.append(decision);
      return item;
    }));
    syncActions();
  }

  function pdfLink(url: string): HTMLAnchorElement {
    const source = document.createElement("a");
    source.href = url;
    source.target = "_blank";
    source.rel = "noopener";
    source.textContent = t("advisor.document.open");
    return source;
  }

  function renderDocuments(documents: AdvisorDocument[]): void {
    documentsElement.replaceChildren(...documents.map((entry) => {
      const item = document.createElement("article");
      const label = document.createElement("label");
      const checkbox = document.createElement("input");
      const copy = document.createElement("span");
      const title = document.createElement("strong");
      const summary = document.createElement("span");
      const meta = document.createElement("span");
      item.className = "advisor-document";
      item.dataset.testid = "advisor-document";
      label.className = "advisor-document-choice";
      checkbox.type = "checkbox";
      checkbox.value = entry.name;
      checkbox.dataset.testid = "advisor-document-checkbox";
      copy.className = "advisor-document-copy";
      title.textContent = entry.title;
      summary.textContent = entry.summary;
      meta.className = "advisor-document-meta";
      meta.textContent = `${entry.source} · ${t("advisor.document.rules", { count: entry.ruleCount })}`;
      copy.append(title, summary, meta);
      label.append(checkbox, copy);
      item.append(label, pdfLink(entry.documentUrl));
      return item;
    }));
    syncActions();
  }

  async function loadDocuments(): Promise<void> {
    if (loadingDocuments || documentsElement.childElementCount || activeController || bjd.checked) return;
    loadingDocuments = true;
    setStatus(t("advisor.loading"));
    reloadButton.hidden = true;
    try {
      const response = await apiFetch("/api/advisor/docs", { headers: { Accept: "application/json" } });
      if (!response.ok) throw new Error(await extractErrorMessage(response, t("advisor.loadError")));
      const payload = (await response.json()) as AdvisorDocument[];
      if (!Array.isArray(payload)) throw new Error(t("advisor.loadError"));
      renderDocuments(payload);
      if (!bjd.checked) setStatus("");
    } catch (error) {
      if (bjd.checked) return;
      documentsElement.replaceChildren();
      reloadButton.hidden = false;
      setStatus(error instanceof Error && error.message.trim() ? error.message : t("advisor.loadError"), true);
    } finally {
      loadingDocuments = false;
    }
  }

  function finishValidation(controller: AbortController): void {
    if (activeController !== controller) return;
    activeController = null;
    setBusy(false);
    dispatchWorkspaceBusy(root, false, "editor");
  }

  async function validate(): Promise<void> {
    if (activeController || root.dataset.workspaceBusy === "true") return;
    const text = getPlainText(editor);
    if (isApiLocked(root)) { setStatus(t("advisor.authRequired"), true); return; }
    if (exceedsTextLimit(root, text)) return;
    if (!text.trim()) { setStatus(t("advisor.emptyText"), true); return; }
    const docs = selected(documentsElement);
    if (!bjd.checked && !docs.length) { setStatus(t("advisor.selectDocument"), true); return; }
    const selection = bjd.checked ? { profiles: ["RRB", ...selected(profiles)] } : { docs };
    const controller = new AbortController();
    activeController = controller;
    setAdvisorMark(editor, null);
    findings = [];
    let checked = 0;
    let total = 0;
    originalText = text;
    renderFindings();
    setBusy(true);
    setStatus(t("advisor.progress", { checked: 0, total: 0, count: 0 }));
    try {
      const response = await apiFetch("/api/advisor/validate", {
        method: "POST",
        headers: { Accept: "text/event-stream", "Content-Type": "application/json" },
        body: JSON.stringify({ text, ...selection }),
        signal: controller.signal,
      });
      if (!response.ok || !response.body) throw new Error(await extractErrorMessage(response, t("advisor.error")));
      let completion: boolean | undefined;
      await consumeAdvisorSse(response.body, (event) => {
        if (activeController !== controller || originalText !== text) return;
        if (completion !== undefined) throw new Error(t("advisor.error"));
        if (event.event === "error") throw new Error(event.data.message || t("advisor.error"));
        if (event.event === "complete") {
          if (typeof event.data.incomplete !== "boolean") throw new Error(t("advisor.error"));
          completion = event.data.incomplete;
          return;
        }
        if (event.event === "progress") {
          checked = event.data.checked;
          total = event.data.total;
        } else {
          const replacement = event.data.replacement?.replace(/\r\n?/g, "\n") ?? null;
          const finding = { ...event.data, replacement: replacement === event.data.matchedText ? null : replacement };
          findings.push({ ...finding, selected: finding.replacement !== null && !overlapsSelection(finding) });
          renderFindings();
        }
        setStatus(t("advisor.progress", { checked, total, count: findings.length }));
      });
      if (activeController !== controller) return;
      if (typeof completion !== "boolean" || originalText !== text || getPlainText(editor) !== text) {
        throw new Error(t("advisor.error"));
      }
      setStatus(t(completion ? "advisor.incomplete" : "advisor.complete", { count: findings.length }));
    } catch (error) {
      if (controller.signal.aborted || activeController !== controller) return;
      controller.abort();
      clearFindingState();
      setStatus(error instanceof Error && !(error instanceof SyntaxError) && error.message.trim()
        ? error.message : t("advisor.error"), true);
    } finally {
      finishValidation(controller);
    }
  }

  function openReview(): void {
    if (activeController || root.dataset.workspaceBusy === "true") return;
    const text = originalText;
    if (!text || text !== getPlainText(editor)) {
      clearFindingState(t("review.stale"));
      return;
    }
    const selected = findings.filter((finding) => finding.selected)
      .sort((left, right) => left.start - right.start);
    if (!selected.length) return;
    const segments: RewriteDiffSegment[] = [];
    let cursor = 0;
    for (const { start, end, matchedText, replacement } of selected) {
      if (!Number.isInteger(start) || !Number.isInteger(end) || start < cursor
        || end <= start || end > text.length || text.slice(start, end) !== matchedText || replacement === null) {
        setStatus(t("review.stale"), true);
        return;
      }
      if (start > cursor) segments.push({ kind: "text", value: text.slice(cursor, start) });
      segments.push({
        kind: "change",
        hunk: { key: `hunk-${start}`, removedText: matchedText, addedText: replacement },
      });
      cursor = end;
    }
    if (cursor < text.length) segments.push({ kind: "text", value: text.slice(cursor) });
    if (!review.open({
      source: "advisor",
      title: t("advisor.review.title"),
      original: text,
      segments,
      onClose: () => {
        if (getPlainText(editor) !== text) clearFindingState();
      },
    })) setStatus(t("review.stale"), true);
  }

  function cancel(): void {
    if (!activeController) return;
    const controller = activeController;
    controller.abort();
    finishValidation(controller);
    clearFindingState(t("advisor.cancelled"));
  }

  options.addEventListener("change", () => {
    demo.hidden = bjd.checked;
    profiles.hidden = !bjd.checked;
    clearFindingState();
    if (bjd.checked) reloadButton.hidden = true;
    else void loadDocuments();
  });
  startButton.addEventListener("click", () => void validate());
  cancelButton.addEventListener("click", cancel);
  reloadButton.addEventListener("click", () => void loadDocuments());
  previewButton.addEventListener("click", openReview);
  root.addEventListener("workspace:busy-changed", syncActions);
  root.addEventListener("advisor:visibility-changed", () => {
    if (panel.hidden) {
      setAdvisorMark(editor, null);
      return;
    }
    if (isApiLocked(root)) setStatus(t("advisor.authRequired"), true);
    else void loadDocuments();
    syncActions();
  });
  root.addEventListener("editor:text-changed", () => {
    if (root.dataset.reviewSource === "advisor") return;
    if (originalText !== null && getPlainText(editor) !== originalText) clearFindingState();
    else syncActions();
  });
  setStatus(isApiLocked(root) ? t("advisor.authRequired") : "", isApiLocked(root));
  syncActions();
}
