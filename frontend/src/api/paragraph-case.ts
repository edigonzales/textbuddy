import type { TextCorrectionBlock } from "./text-correction";

export function filterParagraphCase(
  text: string,
  blocks: readonly TextCorrectionBlock[],
  paragraphStarts: ReadonlySet<number>,
): TextCorrectionBlock[] {
  return blocks.filter(({ ruleId, offset, length, replacements }) => {
    if (ruleId !== "DE_CASE" || replacements.length !== 1) return true;
    let start = offset;
    while (start > 0 && /[\t\p{Zs}]/u.test(text[start - 1])) start--;
    if (!paragraphStarts.has(start)) return true;

    const word = text.slice(offset, offset + length);
    if (!/^\p{Lu}[\p{L}\p{M}]*$/u.test(word)) return true;
    return replacements[0] !== word.replace(/^./u, letter => letter.toLowerCase());
  });
}
