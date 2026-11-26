export type Finding = {
  id: string;
  paragraph: string;
  anchor: string;
  operation: "insertBefore" | "replace";
  replacement: string;
  comment: string;
};

export class ManualReview extends Error {}

export function parseCases(tsv: string): Finding[] {
  const [header, ...lines] = tsv.replace(/\r?\n$/, "").split(/\r?\n/);
  if (header !== "id\tparagraph\tanchor\toperation\treplacement\tcomment" || !lines.length) {
    throw new Error("Die Prüffalltabelle ist ungültig.");
  }
  const ids = new Set<string>();
  return lines.map(line => {
    const [id, paragraph, anchor, operation, replacement, comment, ...extra] = line.split("\t");
    if (!id || id === "noop" || ids.has(id) || !paragraph || !anchor || !replacement || !comment || extra.length
        || (operation !== "insertBefore" && operation !== "replace")) {
      throw new Error("Die Prüffalltabelle ist ungültig.");
    }
    ids.add(id);
    return { id, paragraph, anchor, operation, replacement, comment };
  });
}

export function uniqueParagraph<T>(paragraphs: readonly T[], text: (paragraph: T) => string, expected: string): T {
  const matches = paragraphs.filter(paragraph => text(paragraph) === expected);
  if (!matches.length) {
    throw new ManualReview("Der erwartete Absatz fehlt oder wurde geändert.");
  }
  if (matches.length > 1) {
    throw new ManualReview("Der erwartete Absatz kommt mehrfach vor.");
  }
  return matches[0];
}

export function anchorStart({ paragraph, anchor }: Finding): number {
  const start = paragraph.indexOf(anchor);
  if (start < 0 || paragraph.indexOf(anchor, start + 1) >= 0) {
    throw new ManualReview("Die Fundstelle im Absatz ist mehrdeutig oder fehlt.");
  }
  return start;
}
