declare const Office: {
  onReady(): Promise<{ host: string | null }>;
  context: { requirements: { isSetSupported(name: string, version: string): boolean } };
};

declare const Word: {
  run<T>(batch: (context: WordContext) => Promise<T>): Promise<T>;
};

interface WordContext {
  document: WordDocument;
  sync(): Promise<void>;
}

type TrackingMode = "Off" | "TrackAll" | "TrackMineOnly";

interface WordDocument {
  body: WordBody;
  changeTrackingMode: TrackingMode;
  load(properties: string): void;
}

interface WordResult<T> {
  value: T;
}

interface WordCollection<T> {
  items: T[];
  load(properties: string): void;
}

interface WordBody {
  text: string;
  paragraphs: WordCollection<WordParagraph>;
  load(properties: string): void;
  getOoxml(): WordResult<string>;
  getReviewedText(version: "Original" | "Current"): WordResult<string>;
  getComments(): WordCollection<unknown>;
}

interface WordParagraph {
  text: string;
  search(text: string, options: { matchCase: true }): WordCollection<WordRange>;
}

interface WordRange {
  text: string;
  select(): void;
  insertComment(text: string): unknown;
  insertText(text: string, location: "Start" | "Replace"): WordRange;
}
