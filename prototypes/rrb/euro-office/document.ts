import type { CorrectionRange } from "../../../frontend/src/api/text-correction";

export interface Snapshot {
  paragraphs: { index: number; text: string }[];
  tables: number;
  other: number;
}

export interface Target {
  index: number;
  fragment: string;
}

type Navigation = "selected" | "stale" | "manual";
type CommandResult = Snapshot | Navigation;

interface TextOptions {
  Numbering: boolean;
  NewLineSeparator: string;
  TabSymbol: string;
}

interface EditorElement {
  GetClassType(): string;
  GetText(options: TextOptions): string;
  Search(text: string, matchCase: boolean): { GetText(options: TextOptions): string; Select(): void }[];
}

declare const Api: {
  GetDocument(): { GetElementsCount(): number; GetElement(index: number): EditorElement | null };
};

declare global {
  const Asc: {
    scope: { snapshot?: Snapshot; target?: Target };
    plugin: {
      init(): void;
      callCommand(command: () => CommandResult, close: false, recalculate: false,
        callback: (result?: CommandResult) => void): void;
    };
  };
}

export function targetFor(snapshot: Snapshot, range: CorrectionRange): Target | null {
  if (!range.length) return null;
  let offset = range.offset;
  for (const { index, text } of snapshot.paragraphs) {
    if (offset < text.length) {
      if (offset + range.length > text.length) return null;
      const fragment = text.slice(offset, offset + range.length);
      if (text.indexOf(fragment) !== offset || text.lastIndexOf(fragment) !== offset) return null;
      return { index, fragment };
    }
    offset -= text.length + 1;
    if (offset < 0) return null;
  }
  return null;
}

// Euro-Office runs this function as source in the editor. It cannot close over panel variables.
function documentCommand(): CommandResult {
  const document = Api.GetDocument();
  const options = { Numbering: false, NewLineSeparator: "\n", TabSymbol: "\t" };
  const current: Snapshot = { paragraphs: [], tables: 0, other: 0 };
  for (let index = 0; index < document.GetElementsCount(); index++) {
    const element = document.GetElement(index);
    if (element && element.GetClassType() === "paragraph") {
      // GetText appends a paragraph terminator. A manual break is already a single LF.
      current.paragraphs.push({ index, text: element.GetText(options).replace(/\r\n$/, "") });
    } else if (element && element.GetClassType() === "table") {
      current.tables++;
    } else {
      current.other++;
    }
  }
  const { snapshot, target } = Asc.scope;
  if (!target) return current;
  // Re-read and select in the same host command. Run boundaries need not coincide with UTF-16 offsets.
  if (JSON.stringify(current) !== JSON.stringify(snapshot)) return "stale";
  const paragraph = document.GetElement(target.index);
  if (!paragraph) return "manual";
  const ranges = paragraph.Search(target.fragment, true);
  if (ranges.length !== 1 || !ranges[0] || ranges[0].GetText(options) !== target.fragment) return "manual";
  ranges[0].Select();
  return "selected";
}

function runCommand(scope: typeof Asc.scope): Promise<CommandResult> {
  return new Promise((resolve, reject) => {
    Asc.scope = scope;
    Asc.plugin.callCommand(documentCommand, false, false, result => {
      Asc.scope = {};
      if (result) resolve(result);
      else reject(new Error("Editor command failed"));
    });
  });
}

export async function readDocument(): Promise<Snapshot> {
  const result = await runCommand({});
  if (typeof result === "string") throw new Error("Document unavailable");
  return result;
}

export async function reveal(snapshot: Snapshot, target: Target): Promise<Navigation> {
  const result = await runCommand({ snapshot, target });
  return typeof result === "string" ? result : "manual";
}
