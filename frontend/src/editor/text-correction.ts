import type { Editor } from "@tiptap/core";

import { apiFetch, exceedsTextLimit, isApiLocked } from "./api-fetch";
import { shouldTriggerCorrectionImmediately } from "./correction-scheduling";
import { plainTextRangeToDocumentRange, setTextCorrections } from "./correction-mark-extension";
import { extractErrorMessage } from "./http-error";
import {
  loadDictionaryWords,
  saveDictionaryWords,
  filterCorrectionBlocksByDictionary,
  isDictionaryWord,
  normalizeDictionaryWord,
} from "./local-dictionary";
import { getPlainText, plainTextDocument } from "./plain-text";
import { normalizeRequestedLanguage } from "./request-language";
import type {
  CorrectionElements,
  CorrectionStateChangedDetail,
  EditorTextChangedDetail,
  TextCorrectionBlock,
  TextCorrectionResponse,
} from "./types";
import { t } from "./ui-i18n";

const CORRECTION_DEBOUNCE_MS = 350;
const IDLE_MESSAGE = "";
const DEBOUNCE_MESSAGE = t("correction.status.debounce");
const LOADING_MESSAGE = t("correction.status.loading");
const ERROR_MESSAGE = t("correction.status.error");
const AUTH_REQUIRED_MESSAGE = t("correction.status.authRequired");

function createProblemBadge(index: number): HTMLElement {
  const badge = document.createElement("span");
  badge.className = "problem-index";
  badge.textContent = t("correction.problem.badge", { index: index + 1 });
  return badge;
}

function extractProblemText(original: string, block: TextCorrectionBlock): string {
  return original.slice(block.offset, block.offset + block.length) ||
    t("correction.problem.emptyFragment");
}

function isAbortError(error: unknown): boolean {
  return error instanceof DOMException
    ? error.name === "AbortError"
    : error instanceof Error && error.name === "AbortError";
}

function selectedLanguage(elements: CorrectionElements): string {
  return normalizeRequestedLanguage(elements.languageSelect.value);
}

function problemCountMessage(count: number): string {
  return count === 0
    ? t("correction.status.noProblems")
    : t("correction.status.problemCount", { count });
}

export function mountTextCorrectionBridge(
  editor: Editor,
  root: HTMLElement,
  elements: CorrectionElements,
): void {
  let debounceHandle: number | undefined;
  let latestRequestId = 0;
  let activeRequest: AbortController | null = null;
  let currentText = getPlainText(editor);
  let currentBlocks: TextCorrectionBlock[] = [];
  const dictionaryWords = new Set(loadDictionaryWords());

  function setPanelState(
    state: CorrectionStateChangedDetail["state"],
    message: string,
    count = 0,
  ): void {
    elements.panel.dataset.correctionState = state;
    elements.panel.setAttribute("aria-busy", state === "loading" ? "true" : "false");
    elements.status.setAttribute("role", state === "error" ? "alert" : "status");
    elements.status.setAttribute("aria-live", state === "error" ? "assertive" : "polite");
    elements.status.setAttribute("aria-atomic", "true");
    elements.status.textContent = message;
    root.dispatchEvent(
      new CustomEvent<CorrectionStateChangedDetail>("correction:state-changed", {
        bubbles: true,
        detail: { state, message, count },
      }),
    );
  }

  function focusProblem(block: TextCorrectionBlock): void {
    const range = plainTextRangeToDocumentRange(editor.state.doc, block.offset, block.length);
    if (range) {
      editor.chain().focus().setTextSelection(range).run();
    }
  }

  function applySuggestion(original: string, block: TextCorrectionBlock, replacement: string): void {
    const activeText = getPlainText(editor);
    if (activeText !== original || !currentBlocks.includes(block)) {
      return;
    }
    const nextText = activeText.slice(0, block.offset) + replacement +
      activeText.slice(block.offset + block.length);
    editor.commands.setContent(plainTextDocument(nextText));
    editor.commands.focus();
  }

  function addDictionaryWord(candidate: string): void {
    const normalizedWord = normalizeDictionaryWord(candidate);
    if (!isDictionaryWord(normalizedWord) || dictionaryWords.has(normalizedWord)) {
      elements.dictionaryInput.value = "";
      elements.dictionaryInput.setCustomValidity("");
      return;
    }

    dictionaryWords.add(normalizedWord);
    elements.dictionaryInput.value = "";
    elements.dictionaryInput.setCustomValidity("");
    updateDictionary();
  }

  function removeDictionaryWord(word: string): void {
    if (!dictionaryWords.delete(word)) {
      return;
    }
    updateDictionary();
  }

  function updateDictionary(): void {
    saveDictionaryWords([...dictionaryWords]);
    renderDictionaryWords();
    if (currentBlocks.length) renderProblems();
  }

  function createProblemItem(
    original: string,
    block: TextCorrectionBlock,
    index: number,
  ): HTMLElement {
    const item = document.createElement("article");
    const header = document.createElement("button");
    const fragment = document.createElement("code");
    const title = document.createElement("p");
    const detail = document.createElement("p");
    const suggestions = document.createElement("div");
    const problemText = extractProblemText(original, block);

    item.className = "problem-item";
    item.dataset.testid = "correction-problem-item";
    item.setAttribute("role", "listitem");
    header.type = "button";
    header.className = "problem-item-head problem-focus-button";
    header.dataset.correctionFocusIndex = String(index);
    header.setAttribute("aria-label", `${t("correction.problem.badge", { index: index + 1 })}: ${problemText}`);
    header.append(createProblemBadge(index));
    fragment.className = "problem-fragment";
    fragment.textContent = problemText;
    header.append(fragment);
    title.className = "problem-message";
    title.textContent = block.shortMessage || block.message || t("correction.problem.defaultTitle");
    detail.className = "problem-detail";
    detail.textContent = block.message || t("correction.problem.defaultDetail");
    suggestions.className = "problem-suggestions";

    if (block.replacements.length === 0) {
      const emptyState = document.createElement("span");
      emptyState.className = "problem-empty";
      emptyState.textContent = t("correction.problem.noSuggestion");
      suggestions.append(emptyState);
    } else {
      block.replacements.slice(0, 3).forEach((replacement) => {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "suggestion-button";
        button.dataset.testid = "correction-suggestion";
        button.textContent = replacement === "" ? t("correction.suggestion.delete")
          : replacement.trim() ? replacement : t("correction.suggestion.whitespace");
        button.addEventListener("click", (event) => {
          event.stopPropagation();
          applySuggestion(original, block, replacement);
        });
        suggestions.append(button);
      });
    }

    if (isDictionaryWord(problemText)) {
      const dictionaryButton = document.createElement("button");
      dictionaryButton.type = "button";
      dictionaryButton.className = "dictionary-inline-button";
      dictionaryButton.dataset.testid = "dictionary-add-problem";
      dictionaryButton.textContent = t("correction.problem.markKnown");
      dictionaryButton.addEventListener("click", (event) => {
        event.stopPropagation();
        addDictionaryWord(problemText);
      });
      suggestions.append(dictionaryButton);
    }

    header.addEventListener("click", () => focusProblem(block));
    item.append(header, title, detail, suggestions);
    return item;
  }

  function renderProblems(): void {
    const blocks = filterCorrectionBlocksByDictionary(currentText, currentBlocks, dictionaryWords);
    setTextCorrections(editor, blocks);
    elements.list.replaceChildren(
      ...blocks.map((block, index) => createProblemItem(currentText, block, index)),
    );
    setPanelState("success", problemCountMessage(blocks.length), blocks.length);
  }

  function renderDictionaryWords(): void {
    const words = [...dictionaryWords].sort((left, right) => left.localeCompare(right));
    elements.dictionaryEmpty.hidden = words.length > 0;
    elements.dictionaryList.replaceChildren(
      ...words.map((word) => {
        const item = document.createElement("li");
        const label = document.createElement("span");
        const removeButton = document.createElement("button");
        item.className = "dictionary-word";
        item.dataset.testid = "dictionary-word-item";
        label.className = "dictionary-word-label";
        label.textContent = word;
        removeButton.type = "button";
        removeButton.className = "dictionary-word-remove";
        removeButton.dataset.testid = "dictionary-word-remove";
        removeButton.textContent = t("correction.dictionary.remove");
        removeButton.addEventListener("click", () => removeDictionaryWord(word));
        item.append(label, removeButton);
        return item;
      }),
    );
  }

  async function requestCorrections(
    requestId: number,
    originalText: string,
    language: string,
  ): Promise<void> {
    const controller = new AbortController();
    activeRequest = controller;
    try {
      const response = await apiFetch("/api/text-correction", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ text: originalText, language }),
        signal: controller.signal,
      });
      if (!response.ok) {
        throw new Error(await extractErrorMessage(response, ERROR_MESSAGE));
      }

      const payload = (await response.json()) as TextCorrectionResponse;
      if (
        requestId !== latestRequestId ||
        getPlainText(editor) !== originalText ||
        selectedLanguage(elements) !== language
      ) {
        return;
      }
      if (payload.original !== originalText || !Array.isArray(payload.blocks)) {
        throw new Error(ERROR_MESSAGE);
      }
      currentBlocks = payload.blocks;
      renderProblems();
    } catch (error) {
      if (isAbortError(error) || requestId !== latestRequestId) {
        return;
      }
      setPanelState("error", error instanceof Error && error.message.trim() ? error.message : ERROR_MESSAGE);
    } finally {
      if (activeRequest === controller) {
        activeRequest = null;
      }
    }
  }

  function scheduleCorrection(nextText: string, force = false): void {
    const previousText = currentText;
    if (!force && previousText === nextText) {
      // A paragraph and a hard break share one LF but occupy different editor positions.
      if (currentBlocks.length) renderProblems();
      return;
    }

    latestRequestId += 1;
    if (typeof debounceHandle === "number") {
      window.clearTimeout(debounceHandle);
      debounceHandle = undefined;
    }
    activeRequest?.abort();
    activeRequest = null;
    currentText = nextText;
    currentBlocks = [];
    setTextCorrections(editor, []);
    elements.list.replaceChildren();

    if (isApiLocked(root)) {
      setPanelState("error", AUTH_REQUIRED_MESSAGE);
      return;
    }
    if (exceedsTextLimit(root, nextText) || !nextText.trim()) {
      setPanelState("idle", IDLE_MESSAGE);
      return;
    }

    const requestId = latestRequestId;
    const language = selectedLanguage(elements);
    const immediate = force || shouldTriggerCorrectionImmediately(previousText, nextText);
    setPanelState("loading", immediate ? LOADING_MESSAGE : DEBOUNCE_MESSAGE);

    const execute = () => {
      debounceHandle = undefined;
      void requestCorrections(requestId, nextText, language);
    };
    if (immediate) {
      execute();
    } else {
      debounceHandle = window.setTimeout(execute, CORRECTION_DEBOUNCE_MS);
    }
  }

  elements.dictionaryForm.addEventListener("submit", (event) => {
    event.preventDefault();
    addDictionaryWord(elements.dictionaryInput.value);
  });
  elements.dictionaryInput.addEventListener("input", () => {
    elements.dictionaryInput.setCustomValidity("");
  });
  elements.languageSelect.addEventListener("change", () => scheduleCorrection(currentText, true));
  root.addEventListener("correction:retry", () => scheduleCorrection(currentText, true));
  root.addEventListener("editor:text-changed", (event) => {
    scheduleCorrection((event as CustomEvent<EditorTextChangedDetail>).detail.text);
  });

  renderDictionaryWords();
  setPanelState("idle", isApiLocked(root) ? AUTH_REQUIRED_MESSAGE : IDLE_MESSAGE);
}
