export interface CorrectionRequest {
  text: string;
  language: string;
}

export interface CorrectionRange {
  offset: number;
  length: number;
}

export interface TextCorrectionBlock extends CorrectionRange {
  message: string;
  shortMessage: string;
  ruleId: string;
  replacements: string[];
}

export type CorrectionTransport = (
  path: string,
  init: { method: "POST"; headers: Record<string, string>; body: string; signal?: AbortSignal },
) => Promise<{ status: number; json(): Promise<unknown> }>;

export class CorrectionError extends Error {
  constructor(readonly status: number) {
    super("Text correction failed");
  }
}

function isBoundary(text: string, index: number): boolean {
  return index >= 0 && index <= text.length && (text.codePointAt(index - 1) ?? 0) <= 0xffff;
}

function validBlock(text: string, value: unknown): value is TextCorrectionBlock {
  if (!value || typeof value !== "object") return false;
  const { offset, length, message, shortMessage, ruleId, replacements } = value as Partial<TextCorrectionBlock>;
  return typeof offset === "number" && Number.isInteger(offset)
    && typeof length === "number" && Number.isInteger(length) && length >= 0
    && isBoundary(text, offset) && isBoundary(text, offset + length)
    && typeof message === "string" && typeof shortMessage === "string" && typeof ruleId === "string"
    && Array.isArray(replacements) && replacements.every(item => typeof item === "string");
}

export async function checkText(
  { text, language }: CorrectionRequest,
  transport: CorrectionTransport,
  signal?: AbortSignal,
): Promise<TextCorrectionBlock[]> {
  signal?.throwIfAborted();
  let status = 0;
  try {
    const response = await transport("/api/text-correction", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text, language }),
      signal,
    });
    status = response.status;
    if (status === 200) {
      const payload = await response.json() as { original?: unknown; blocks?: unknown } | null;
      if (!signal?.aborted && payload?.original === text && Array.isArray(payload.blocks)
        && payload.blocks.every(block => validBlock(text, block))) {
        return payload.blocks;
      }
    }
  } catch {
    // Never propagate transport errors or parser excerpts to a user interface.
  }
  signal?.throwIfAborted();
  throw new CorrectionError(status);
}
