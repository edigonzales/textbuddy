import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

class DocxPrototypeTest {
    private static final Path INPUT = Path.of("prototypes/rrb/fixtures/rrb.docx");
    private static final Path CASES = Path.of("prototypes/rrb/cases.tsv");
    private static final String WORD = DocxPrototype.WORD;
    private static final String YEAR_PARAGRAPH =
            "Für die Musterverordnung vom 4. Mai 2021 ist der Stand des Entwurfs massgebend.";
    private static final String BRACKET_PARAGRAPH =
            "Die Unterlagen nennen Fr.\u00a0120.00 und den Musterbeleg BBl 2099 123).";
    private static final String BRACKET_ANCHOR = "BBl 2099 123";

    record Glyph(char value, Element formatting) {
        boolean matches(Glyph other) {
            return value == other.value && (formatting == null ? other.formatting == null
                    : formatting.isEqualNode(other.formatting));
        }
    }

    public static void main(String[] args) throws IOException {
        try (var paths = new TestFiles()) {
            byte[] originalBytes = Files.readAllBytes(INPUT);
            Map<String, byte[]> original = DocxPrototype.readPackage(INPUT);
            Document originalDocument = parseMain(original);
            Path noChanges = paths.resolve("noop.docx");
            run(INPUT, "noop", "revision", noChanges);
            check(Arrays.equals(originalBytes, Files.readAllBytes(noChanges)), "Leerlauf liefert dasselbe DOCX");

            Path year = paths.resolve("jahr.docx");
            run(INPUT, "jahr", "revision", year);
            Map<String, byte[]> yearPackage = DocxPrototype.readPackage(year);
            assertPartChanges(original, yearPackage, Set.of(DocxPrototype.MAIN));
            Document yearDocument = parseMain(yearPackage);
            Element deletion = one(yearDocument, "del");
            Element insertion = one(yearDocument, "ins");
            check(collectText(deletion, "delText").equals("2021"), "Vollständige alte Jahreszahl in Löschung");
            check(deletion.getElementsByTagNameNS(WORD, "r").getLength() == 2, "Löschung umfasst zwei Word-Runs");
            check(collectText(insertion, "t").equals("2022"), "Neue Jahreszahl in Einfügung");
            check(!deletion.getAttributeNS(WORD, "id").equals(insertion.getAttributeNS(WORD, "id")),
                    "Revisionen haben unterschiedliche IDs");
            assertAuthentoredRevision(deletion);
            assertAuthentoredRevision(insertion);
            assertProjection(originalDocument, yearDocument, false, YEAR_PARAGRAPH, "2021", "2021");
            assertProjection(originalDocument, yearDocument, true, YEAR_PARAGRAPH, "2021", "2022");

            Path bracket = paths.resolve("klammer.docx");
            run(INPUT, "klammer", "revision", bracket);
            Map<String, byte[]> bracketPackage = DocxPrototype.readPackage(bracket);
            assertPartChanges(original, bracketPackage, Set.of(DocxPrototype.MAIN));
            Document bracketDocument = parseMain(bracketPackage);
            Element bracketInsertion = one(bracketDocument, "ins");
            check(collectText(bracketInsertion, "t").equals("("), "Einfügung enthält nur die fehlende Klammer");
            check(bracketDocument.getElementsByTagNameNS(WORD, "del").getLength() == 0,
                    "Klammerfall erzeugt eine reine Einfügung");
            assertAuthentoredRevision(bracketInsertion);
            assertProjection(originalDocument, bracketDocument, false, BRACKET_PARAGRAPH, BRACKET_ANCHOR, BRACKET_ANCHOR);
            assertProjection(originalDocument, bracketDocument, true, BRACKET_PARAGRAPH, BRACKET_ANCHOR, "(" + BRACKET_ANCHOR);

            Path comment = paths.resolve("kommentar.docx");
            run(INPUT, "klammer", "comment", comment);
            Map<String, byte[]> commentPackage = DocxPrototype.readPackage(comment);
            assertPartChanges(original, commentPackage,
                    Set.of(DocxPrototype.MAIN, DocxPrototype.COMMENTS, DocxPrototype.MAIN_REL, DocxPrototype.CONTENT_TYPES));
            verifyComment(commentPackage);
            assertProjection(originalDocument, parseMain(commentPackage), true,
                    BRACKET_PARAGRAPH, BRACKET_ANCHOR, BRACKET_ANCHOR);

            reject(INPUT, "mehrdeutig", "revision", paths.resolve("duplicate.docx"), "mehrdeutig");
            reject(INPUT, "format", "revision", paths.resolve("format.docx"), "gemischt formatiert");
            reject(INPUT, "veraltet", "revision", paths.resolve("stale.docx"), "erwartete Absatz fehlt");
            reject(year, "klammer", "revision", paths.resolve("existing-revision.docx"), "bestehende Kommentare oder Revisionen");
            reject(comment, "jahr", "revision", paths.resolve("existing-comment.docx"), "Paket enthält Kommentare");
            verifyFormattingBoundary(paths);
            verifyExistingMarks(paths, original);
            verifyCaseSelection(paths);
            try {
                run(INPUT, "noop", "revision", INPUT);
                throw new AssertionError("Existierende Eingabedatei als Ausgabe angenommen");
            } catch (IOException expected) {
                check(expected.getMessage().contains("Ausgabedatei muss neu sein"), "Explizite Ablehnung derselben Datei");
            }
            check(Arrays.equals(originalBytes, Files.readAllBytes(INPUT)), "Originaldatei bleibt bytegleich");
        }
        System.out.println("DOCX-Prototyp: Kopie, Einfügung, Ersetzung, Kommentar und Schutzfälle erfolgreich.");
    }

    private static void verifyFormattingBoundary(TestFiles paths) throws IOException {
        Path cases = paths.resolve("formatgrenze.tsv");
        Files.writeString(cases, Files.readString(CASES)
                + "grenze\tDie Kennzeichnung lautet A12.\tA\tinsertBefore\t(\tFormatgrenze.\n");
        for (String mode : List.of("revision", "comment")) {
            reject(INPUT, cases, "grenze", mode, paths.resolve("formatgrenze-" + mode + ".docx"), "gemischt formatiert");
        }
    }

    private static void verifyExistingMarks(TestFiles paths, Map<String, byte[]> original) throws IOException {
        Path tableChange = paths.resolve("tabellenrevision.docx");
        addPackageMark(original, tableChange, DocxPrototype.MAIN, "tblGrid", WORD, "w:tblGridChange");
        reject(tableChange, "klammer", "revision", paths.resolve("table-change.docx"), "bestehende Kommentare oder Revisionen");

        Path conflict = paths.resolve("konflikt.docx");
        addPackageMark(original, conflict, DocxPrototype.MAIN, "p",
                "http://schemas.microsoft.com/office/word/2010/wordml", "w14:conflictIns");
        reject(conflict, "klammer", "revision", paths.resolve("existing-conflict.docx"), "bestehende Kommentare oder Revisionen");

        Path protectedInput = paths.resolve("schreibschutz.docx");
        addPackageMark(original, protectedInput, "word/settings.xml", "settings", WORD, "w:writeProtection");
        reject(protectedInput, "klammer", "revision", paths.resolve("protected.docx"), "Dokumentenschutz");
    }

    private static void addPackageMark(Map<String, byte[]> original, Path output, String part, String parent,
                                       String namespace, String name) throws IOException {
        Map<String, byte[]> packageParts = new LinkedHashMap<>(original);
        Document xml = DocxPrototype.parse(packageParts.get(part));
        xml.getElementsByTagNameNS(WORD, parent).item(0).appendChild(xml.createElementNS(namespace, name));
        packageParts.put(part, DocxPrototype.serialize(xml));
        DocxPrototype.writePackage(packageParts, output);
    }

    private static void verifyCaseSelection(TestFiles paths) throws IOException {
        String fixtureCases = Files.readString(CASES);
        String unrelatedCase = Files.readAllLines(CASES).stream().filter(line -> line.startsWith("jahr\t"))
                .findFirst().orElseThrow();
        Path duplicate = paths.resolve("doppelte-fall-id.tsv");
        Files.writeString(duplicate, fixtureCases + unrelatedCase + "\n");
        reject(INPUT, duplicate, "klammer", "revision", paths.resolve("duplicate-id.docx"), "doppelten Fall");
        Path reserved = paths.resolve("reservierte-fall-id.tsv");
        Files.writeString(reserved, fixtureCases + "noop" + unrelatedCase.substring("jahr".length()) + "\n");
        reject(INPUT, reserved, "klammer", "revision", paths.resolve("reserved-id.docx"), "ungültigen");
    }

    private static void verifyComment(Map<String, byte[]> parts) throws IOException {
        Document document = parseMain(parts);
        Element start = one(document, "commentRangeStart");
        Element end = one(document, "commentRangeEnd");
        Element reference = one(document, "commentReference");
        Document commentDocument = DocxPrototype.parse(parts.get(DocxPrototype.COMMENTS));
        Element comment = one(commentDocument, "comment");
        check(start.getParentNode() == end.getParentNode()
                        && start.getParentNode() == reference.getParentNode().getParentNode(),
                "Kommentargrenzen und Referenz gehören zu demselben Absatz");
        String id = start.getAttributeNS(WORD, "id");
        check(!id.isEmpty() && id.equals(end.getAttributeNS(WORD, "id"))
                        && id.equals(reference.getAttributeNS(WORD, "id")) && id.equals(comment.getAttributeNS(WORD, "id")),
                "Kommentargrenzen, Referenz und Kommentarteil verwenden dieselbe ID");
        StringBuilder range = new StringBuilder();
        for (Node node = start.getNextSibling(); node != end; node = node.getNextSibling()) {
            check(node != null, "Kommentargrenzen sind in der richtigen Reihenfolge");
            if (node instanceof Element element) {
                range.append(collectText(element, "t"));
            }
        }
        check(range.toString().equals(BRACKET_ANCHOR), "Kommentar markiert genau den Musterbeleg");
        String[] bracket = Files.readAllLines(CASES).stream()
                .filter(line -> line.startsWith("klammer\t")).findFirst().orElseThrow().split("\t", -1);
        check(collectText(comment, "t").equals(bracket[5]), "Kommentar enthält die vorgegebene Begründung");
        check(DocxPrototype.children(DocxPrototype.parse(parts.get(DocxPrototype.MAIN_REL)).getDocumentElement()).stream()
                .anyMatch(link -> link.getAttribute("Target").equals("comments.xml")
                        && link.getAttribute("Type").equals(DocxPrototype.OFFICE_REL + "comments")),
                "Vorhandener Hauptteil verweist auf den neuen Kommentarteil");
        check(DocxPrototype.children(DocxPrototype.parse(parts.get(DocxPrototype.CONTENT_TYPES)).getDocumentElement()).stream()
                .anyMatch(type -> type.getAttribute("PartName").equals("/" + DocxPrototype.COMMENTS)
                        && type.getAttribute("ContentType").endsWith(".comments+xml")), "Kommentartyp im Paket registriert");
    }

    private static void assertAuthentoredRevision(Element revision) {
        check(revision.getAttributeNS(WORD, "author").equals("Textbuddy")
                        && !revision.getAttributeNS(WORD, "id").isEmpty()
                        && !revision.getAttributeNS(WORD, "date").isEmpty(),
                "Revision hat gültige Urheberangaben und ID");
    }

    private static void assertProjection(Document input, Document output, boolean accept,
                                         String targetParagraph, String anchor, String replacement) {
        List<List<Glyph>> original = projection(input, false);
        List<List<Glyph>> actual = projection(output, accept);
        check(original.size() == actual.size(), "Absatzstruktur bleibt erhalten");
        int targets = 0;
        for (int i = 0; i < original.size(); i++) {
            List<Glyph> expected = original.get(i);
            StringBuilder paragraph = new StringBuilder();
            expected.forEach(glyph -> paragraph.append(glyph.value()));
            if (paragraph.toString().equals(targetParagraph)) {
                targets++;
                int start = paragraph.indexOf(anchor);
                Element formatting = expected.get(start).formatting();
                List<Glyph> updated = new ArrayList<>(expected.subList(0, start));
                for (char value : replacement.toCharArray()) {
                    updated.add(new Glyph(value, formatting));
                }
                updated.addAll(expected.subList(start + anchor.length(), expected.size()));
                expected = updated;
            }
            List<Glyph> actualParagraph = actual.get(i);
            check(actualParagraph.size() == expected.size(), "Textumfang entspricht angenommener oder abgelehnter Version");
            for (int j = 0; j < expected.size(); j++) {
                check(expected.get(j).matches(actualParagraph.get(j)),
                        "Zeichen und direkte Formatierung stimmen in der projizierten Version überein");
            }
        }
        check(targets == 1, "Erwarteter Zielabsatz in der Referenzdatei");
    }

    private static List<List<Glyph>> projection(Document document, boolean accept) {
        var paragraphs = document.getElementsByTagNameNS(WORD, "p");
        List<List<Glyph>> result = new ArrayList<>();
        for (int i = 0; i < paragraphs.getLength(); i++) {
            List<Glyph> characters = new ArrayList<>();
            Element paragraph = (Element) paragraphs.item(i);
            for (Element child : DocxPrototype.children(paragraph)) {
                switch (child.getLocalName()) {
                    case "r" -> appendRun(characters, child, "t");
                    case "ins" -> {
                        if (accept) {
                            DocxPrototype.children(child).forEach(run -> appendRun(characters, run, "t"));
                        }
                    }
                    case "del" -> {
                        if (!accept) {
                            DocxPrototype.children(child).forEach(run -> appendRun(characters, run, "delText"));
                        }
                    }
                    default -> {}
                }
            }
            result.add(characters);
        }
        return result;
    }

    private static void appendRun(List<Glyph> glyphs, Element run, String textTag) {
        Element formatting = (Element) run.getElementsByTagNameNS(WORD, "rPr").item(0);
        for (char value : collectText(run, textTag).toCharArray()) {
            glyphs.add(new Glyph(value, formatting));
        }
    }

    private static String collectText(Element element, String textTag) {
        var texts = element.getElementsByTagNameNS(WORD, textTag);
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < texts.getLength(); i++) {
            value.append(texts.item(i).getTextContent());
        }
        return value.toString();
    }

    private static Element one(Document document, String name) {
        var elements = document.getElementsByTagNameNS(WORD, name);
        check(elements.getLength() == 1, "Genau ein w:" + name + " erwartet");
        return (Element) elements.item(0);
    }

    private static Document parseMain(Map<String, byte[]> parts) throws IOException {
        return DocxPrototype.parse(parts.get(DocxPrototype.MAIN));
    }

    private static void assertPartChanges(Map<String, byte[]> original, Map<String, byte[]> output, Set<String> changed) {
        Set<String> difference = new HashSet<>(output.keySet());
        check(difference.containsAll(original.keySet()), "Alle originalen Paketbestandteile sind vorhanden");
        difference.removeAll(original.keySet());
        for (String name : original.keySet()) {
            if (!Arrays.equals(original.get(name), output.get(name))) {
                difference.add(name);
            }
        }
        check(difference.equals(changed), "Nur die für den Eingriff vorgesehenen Paketbestandteile wurden geändert");
    }

    private static void reject(Path input, String id, String mode, Path output, String reason) throws IOException {
        reject(input, CASES, id, mode, output, reason);
    }

    private static void reject(Path input, Path cases, String id, String mode, Path output, String reason) throws IOException {
        try {
            DocxPrototype.run(input.toString(), cases.toString(), id, mode, output.toString());
        } catch (IOException expected) {
            check(expected.getMessage().contains(reason), "Explizite Ablehnung von " + id);
            check(Files.notExists(output), "Kein Ergebnisdokument für " + id);
            return;
        }
        throw new AssertionError("Unsicherer Fall wurde angenommen: " + id);
    }

    private static void run(Path input, String id, String mode, Path output) throws IOException {
        DocxPrototype.run(input.toString(), CASES.toString(), id, mode, output.toString());
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class TestFiles implements AutoCloseable {
        private final Path directory = Files.createTempDirectory("rrb-docx-test-");

        TestFiles() throws IOException {}

        Path resolve(String name) {
            return directory.resolve(name);
        }

        @Override
        public void close() throws IOException {
            try (var files = Files.list(directory)) {
                for (Path file : files.toList()) {
                    Files.deleteIfExists(file);
                }
            }
            Files.deleteIfExists(directory);
        }
    }
}
