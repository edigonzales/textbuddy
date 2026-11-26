import { anchorStart, ManualReview, uniqueParagraph, type Finding } from "./cases.ts";

const WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
const WORD_2010_NS = "http://schemas.microsoft.com/office/word/2010/wordml";
const REVIEW_MARK = /^(comment(RangeStart|RangeEnd|Reference)|ins|del|moveFrom|moveTo|(moveFrom|moveTo|customXml(Ins|Del|MoveFrom|MoveTo))Range(Start|End)|cell(Ins|Del|Merge)|.*Change)$/;

function named(element: Element, name: string): boolean {
  return element.namespaceURI === WORD_NS && element.localName === name;
}

function wordElements(element: Document | Element, name: string): Element[] {
  return Array.from(element.getElementsByTagNameNS(WORD_NS, name));
}

export function verifyOoxml(xml: string, finding: Finding): void {
  const document = new DOMParser().parseFromString(xml, "application/xml");
  const bodies = wordElements(document, "body").filter(body => body.parentElement && named(body.parentElement, "document"));
  if (bodies.length !== 1 || document.getElementsByTagName("parsererror").length) {
    throw new ManualReview("Word hat keine eindeutig lesbare Dokumentstruktur geliefert.");
  }
  const hasConflict = Array.from(document.getElementsByTagNameNS(WORD_2010_NS, "*")).some(
    element => element.localName.startsWith("conflict") || element.localName.startsWith("customXmlConflict"),
  );
  if (hasConflict || wordElements(document, "*").some(element => REVIEW_MARK.test(element.localName))) {
    throw new ManualReview("Das Dokument enthält bereits Kommentare oder Revisionen.");
  }
  const paragraph = uniqueParagraph(
    Array.from(bodies[0].children).filter(child => named(child, "p")),
    element => wordElements(element, "t").map(node => node.textContent).join(""),
    finding.paragraph,
  );

  const start = anchorStart(finding);
  const first = finding.operation === "insertBefore" && start > 0 ? start - 1 : start;
  const end = start + finding.anchor.length;
  if (Array.from(paragraph.children).some(child => !["pPr", "proofErr", "r"].some(name => named(child, name)))) {
    throw new ManualReview("Der Absatz enthält nicht unterstützte Word-Elemente.");
  }
  let position = 0;
  const formats: (Element | null)[] = [];
  for (const run of Array.from(paragraph.children).filter(child => named(child, "r"))) {
    const children = Array.from(run.children);
    const properties = children.find(child => named(child, "rPr")) ?? null;
    if (children.some(child => child !== properties && !named(child, "t"))) {
      throw new ManualReview("Der Absatz enthält nicht unterstützte Word-Elemente.");
    }
    const next = position + children.filter(child => named(child, "t")).map(child => child.textContent).join("").length;
    if (next > position && next > first && position < end) {
      formats.push(properties?.hasChildNodes() ? properties : null);
    }
    position = next;
  }
  if (!formats.length || formats.some(format => format
    ? !format.isEqualNode(formats[0]) : formats[0] !== null)) {
    throw new ManualReview("Die Fundstelle berührt unterschiedlich formatierte Textsegmente.");
  }
}
