import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

public class DocxPrototype {
    static final String WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String TYPES = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String OFFICE_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    static final String MAIN = "word/document.xml";
    static final String MAIN_REL = "word/_rels/document.xml.rels";
    static final String CONTENT_TYPES = "[Content_Types].xml";
    static final String COMMENTS = "word/comments.xml";
    private static final String HEADER = "id\tparagraph\tanchor\toperation\treplacement\tcomment";
    private static final String WORD_2010 = "http://schemas.microsoft.com/office/word/2010/wordml";
    private static final int MAX_EXPANDED_BYTES = 32 * 1024 * 1024;
    private static final int MAX_PARTS = 1_000;
    private static final Set<String> REVIEW_ELEMENTS = Set.of(
            "ins", "del", "moveFrom", "moveTo", "moveFromRangeStart", "moveFromRangeEnd",
            "moveToRangeStart", "moveToRangeEnd", "commentRangeStart", "commentRangeEnd",
            "commentReference", "cellIns", "cellDel", "cellMerge");

    private record Finding(String paragraph, String anchor, String operation, String replacement, String comment) {}

    private record Run(Element element, Element properties, Element text, String value, int start) {
        int end() {
            return start + value.length();
        }
    }

    private enum Mode {
        REVISION, COMMENT
    }

    public static void main(String[] args) {
        try {
            run(args);
        } catch (IOException | IllegalArgumentException exception) {
            System.err.println(exception.getMessage());
            System.exit(1);
        }
    }

    static void run(String... args) throws IOException {
        if (args.length != 5 || !Set.of("revision", "comment").contains(args[3])) {
            throw new IllegalArgumentException(
                    "Aufruf: DocxPrototype.java INPUT.docx CASES.tsv FALL|noop revision|comment OUTPUT.docx");
        }
        Path input = Path.of(args[0]);
        Path output = Path.of(args[4]).toAbsolutePath().normalize();
        if (Files.exists(output)) {
            throw new IOException("Die Ausgabedatei muss neu sein.");
        }

        Path temporary = Files.createTempFile(output.getParent(), ".rrb-", ".docx");
        try {
            if (args[2].equals("noop")) {
                Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Mode mode = args[3].equals("comment") ? Mode.COMMENT : Mode.REVISION;
                edit(input, readFinding(Path.of(args[1]), args[2]), mode, temporary);
            }
            Files.move(temporary, output);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Finding readFinding(Path path, String id) throws IOException {
        List<String> lines = Files.readAllLines(path);
        if (lines.isEmpty() || !lines.getFirst().equals(HEADER)) {
            throw new IOException("Die TSV-Falldatei hat einen ungültigen Kopf.");
        }
        Finding finding = null;
        Set<String> ids = new HashSet<>();
        for (String line : lines.subList(1, lines.size())) {
            String[] values = line.split("\t", -1);
            if (values.length != 6 || values[0].isEmpty() || values[0].equals("noop") || !ids.add(values[0])
                    || values[1].isEmpty() || values[2].isEmpty() || values[4].isEmpty() || values[5].isEmpty()
                    || !Set.of("insertBefore", "replace").contains(values[3])) {
                throw new IOException("Die TSV-Falldatei enthält einen ungültigen oder doppelten Fall.");
            }
            if (values[0].equals(id)) {
                finding = new Finding(values[1], values[2], values[3], values[4], values[5]);
            }
        }
        if (finding == null) {
            throw new IOException("Unbekannter Testfall.");
        }
        return finding;
    }

    private static void edit(Path input, Finding finding, Mode mode, Path output) throws IOException {
        Map<String, byte[]> parts = readPackage(input);
        Document document = parse(requiredPart(parts, MAIN));
        Document contentTypes = parse(requiredPart(parts, CONTENT_TYPES));
        validatePackage(parts, document, contentTypes);

        Element body = wordChild(document.getDocumentElement(), "body");
        if (body == null) {
            throw new IOException("Nicht unterstützter DOCX-Hauptteil.");
        }
        List<Element> paragraphs = children(body).stream()
                .filter(element -> wordElement(element, "p") && flattenedText(element).equals(finding.paragraph()))
                .toList();
        if (paragraphs.size() != 1) {
            throw new IOException("Manuelle Prüfung nötig. Der erwartete Absatz fehlt oder ist mehrdeutig.");
        }
        int start = finding.paragraph().indexOf(finding.anchor());
        if (start < 0 || finding.paragraph().indexOf(finding.anchor(), start + 1) >= 0) {
            throw new IOException("Manuelle Prüfung nötig. Die Fundstelle fehlt oder ist mehrdeutig.");
        }
        int anchorEnd = start + finding.anchor().length();
        Element paragraph = paragraphs.getFirst();
        List<Run> runs = plainRuns(paragraph);
        if (!String.join("", runs.stream().map(Run::value).toList()).equals(finding.paragraph())) {
            throw new IOException("Manuelle Prüfung nötig. Die Absatzstruktur stimmt nicht mit dem Prüftext überein.");
        }
        List<Run> selected = runs.stream()
                .filter(run -> run.start() < anchorEnd && start < run.end())
                .toList();
        Run first = selected.getFirst();
        boolean insertBefore = finding.operation().equals("insertBefore");
        int formatStart = insertBefore ? Math.max(0, start - 1) : start;
        Element formatting = first.properties();
        boolean mixed = runs.stream()
                .filter(run -> run.start() < anchorEnd && formatStart < run.end())
                .anyMatch(run -> formatting != run.properties()
                        && (formatting == null || run.properties() == null || !formatting.isEqualNode(run.properties())));
        if (mixed) {
            throw new IOException("Manuelle Prüfung nötig. Die Fundstelle berührt gemischt formatierte Textsegmente.");
        }

        String date = Instant.now().toString();
        boolean insertOnly = mode == Mode.REVISION && insertBefore;
        int end = insertOnly ? start : anchorEnd;
        if (insertOnly) {
            selected = List.of(first);
        }
        if (start > first.start()) {
            paragraph.insertBefore(runWithText(first, first.value().substring(0, start - first.start()), "t"), first.element());
        }
        if (mode == Mode.COMMENT) {
            addComment(parts, contentTypes, document, paragraph, selected, start, end, finding.comment(), date);
        } else {
            if (!insertOnly) {
                Element deletion = revision(document, "del", "0", date);
                selectionRuns(selected, start, end, "delText").forEach(deletion::appendChild);
                paragraph.insertBefore(deletion, first.element());
            }
            Element insertion = revision(document, "ins", "1", date);
            insertion.appendChild(runWithText(first, finding.replacement(), "t"));
            paragraph.insertBefore(insertion, first.element());
        }
        Run last = selected.getLast();
        if (end < last.end()) {
            paragraph.insertBefore(runWithText(last, last.value().substring(end - last.start()), "t"), first.element());
        }
        selected.forEach(run -> paragraph.removeChild(run.element()));
        parts.put(MAIN, serialize(document));
        writePackage(parts, output);
    }

    private static void validatePackage(Map<String, byte[]> parts, Document document, Document contentTypes)
            throws IOException {
        Document rootRelationships = parse(requiredPart(parts, "_rels/.rels"));
        List<Element> documentLinks = children(rootRelationships.getDocumentElement()).stream()
                .filter(element -> (OFFICE_REL + "officeDocument").equals(element.getAttribute("Type")))
                .toList();
        if (!wordElement(document.getDocumentElement(), "document") || documentLinks.size() != 1
                || documentLinks.getFirst().getAttribute("TargetMode").equals("External")
                || !Set.of(MAIN, "/" + MAIN).contains(documentLinks.getFirst().getAttribute("Target"))
                || children(contentTypes.getDocumentElement()).stream().noneMatch(element ->
                        ("/" + MAIN).equals(element.getAttribute("PartName"))
                                && ("application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml")
                                        .equals(element.getAttribute("ContentType")))) {
            throw new IOException("Nicht unterstütztes DOCX-Paket.");
        }
        if (parts.keySet().stream().anyMatch(name -> name.startsWith("word/comments")
                || name.startsWith("_xmlsignatures/"))) {
            throw new IOException("Manuelle Prüfung nötig. Das Paket enthält Kommentare oder Signaturen.");
        }
        var elements = document.getElementsByTagNameNS("*", "*");
        for (int i = 0; i < elements.getLength(); i++) {
            Node element = elements.item(i);
            String name = element.getLocalName();
            String namespace = element.getNamespaceURI();
            boolean reviewMark = WORD.equals(namespace) && (REVIEW_ELEMENTS.contains(name) || name.endsWith("Change")
                    || name.startsWith("customXmlInsRange") || name.startsWith("customXmlDelRange")
                    || name.startsWith("customXmlMove"));
            boolean conflict = WORD_2010.equals(namespace)
                    && (name.startsWith("conflict") || name.startsWith("customXmlConflict"));
            if (reviewMark || conflict) {
                throw new IOException("Manuelle Prüfung nötig. Das Dokument enthält bestehende Kommentare oder Revisionen.");
            }
        }
        if (parts.containsKey("word/settings.xml")) {
            Document settings = parse(parts.get("word/settings.xml"));
            if (settings.getElementsByTagNameNS(WORD, "documentProtection").getLength() > 0
                    || settings.getElementsByTagNameNS(WORD, "writeProtection").getLength() > 0) {
                throw new IOException("Manuelle Prüfung nötig. Das Dokument enthält einen Dokumentenschutz.");
            }
        }
    }

    private static String flattenedText(Element paragraph) {
        var texts = paragraph.getElementsByTagNameNS(WORD, "t");
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < texts.getLength(); i++) {
            value.append(texts.item(i).getTextContent());
        }
        return value.toString();
    }

    private static List<Run> plainRuns(Element paragraph) throws IOException {
        List<Run> runs = new ArrayList<>();
        int offset = 0;
        for (Element element : children(paragraph)) {
            if (wordElement(element, "pPr")) {
                continue;
            }
            Element text = wordChild(element, "t");
            Element properties = wordChild(element, "rPr");
            if (!wordElement(element, "r") || text == null || !children(text).isEmpty()
                    || children(element).size() != (properties == null ? 1 : 2)) {
                throw new IOException("Manuelle Prüfung nötig. Der Absatz enthält eine nicht unterstützte Struktur.");
            }
            String value = text.getTextContent();
            if (value.isEmpty()) {
                throw new IOException("Manuelle Prüfung nötig. Der Absatz enthält ein leeres Textsegment.");
            }
            runs.add(new Run(element, properties, text, value, offset));
            offset += value.length();
        }
        return runs;
    }

    private static List<Element> selectionRuns(List<Run> runs, int start, int end, String textTag) {
        List<Element> selection = new ArrayList<>();
        for (Run run : runs) {
            int from = Math.max(start, run.start()) - run.start();
            int to = Math.min(end, run.end()) - run.start();
            selection.add(runWithText(run, run.value().substring(from, to), textTag));
        }
        return selection;
    }

    private static Element runWithText(Run original, String value, String textTag) {
        Element run = (Element) original.element().cloneNode(false);
        if (original.properties() != null) {
            run.appendChild(original.properties().cloneNode(true));
        }
        Element text = (Element) original.text().cloneNode(false);
        if (!wordElement(text, textTag)) {
            text = (Element) text.getOwnerDocument().renameNode(text, WORD, "w:" + textTag);
        }
        if (" \r\n\t".indexOf(value.charAt(0)) >= 0 || " \r\n\t".indexOf(value.charAt(value.length() - 1)) >= 0) {
            text.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        }
        text.setTextContent(value);
        run.appendChild(text);
        return run;
    }

    private static Element revision(Document document, String name, String id, String date) {
        Element revision = markedElement(document, name, id);
        revision.setAttributeNS(WORD, "w:author", "Textbuddy");
        revision.setAttributeNS(WORD, "w:date", date);
        return revision;
    }

    private static void addComment(Map<String, byte[]> parts, Document types, Document document,
                                   Element paragraph, List<Run> selected, int start, int end, String message, String date)
            throws IOException {
        Element first = selected.getFirst().element();
        paragraph.insertBefore(markedElement(document, "commentRangeStart", "0"), first);
        for (Element run : selectionRuns(selected, start, end, "t")) {
            paragraph.insertBefore(run, first);
        }
        paragraph.insertBefore(markedElement(document, "commentRangeEnd", "0"), first);
        Element reference = document.createElementNS(WORD, "w:r");
        reference.appendChild(markedElement(document, "commentReference", "0"));
        paragraph.insertBefore(reference, first);

        Document comments = newDocument();
        Element root = comments.createElementNS(WORD, "w:comments");
        comments.appendChild(root);
        Element comment = revision(comments, "comment", "0", date);
        root.appendChild(comment);
        Element commentParagraph = comments.createElementNS(WORD, "w:p");
        Element commentRun = comments.createElementNS(WORD, "w:r");
        Element text = comments.createElementNS(WORD, "w:t");
        text.setTextContent(message);
        text.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve");
        commentRun.appendChild(text);
        commentParagraph.appendChild(commentRun);
        comment.appendChild(commentParagraph);
        parts.put(COMMENTS, serialize(comments));

        Element override = types.createElementNS(TYPES, "Override");
        override.setAttribute("PartName", "/" + COMMENTS);
        override.setAttribute("ContentType", "application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml");
        types.getDocumentElement().appendChild(override);
        parts.put(CONTENT_TYPES, serialize(types));

        Document relationships;
        if (parts.containsKey(MAIN_REL)) {
            relationships = parse(parts.get(MAIN_REL));
        } else {
            relationships = newDocument();
            relationships.appendChild(relationships.createElementNS(RELATIONSHIPS, "Relationships"));
        }
        List<Element> links = children(relationships.getDocumentElement());
        if (links.stream().anyMatch(link -> link.getAttribute("Type").equals(OFFICE_REL + "comments"))) {
            throw new IOException("Manuelle Prüfung nötig. Das Paket enthält bereits einen Kommentarverweis.");
        }
        Element link = relationships.createElementNS(RELATIONSHIPS, "Relationship");
        String id = "rIdTextbuddyComment";
        while (hasRelationship(links, id)) {
            id += "_";
        }
        link.setAttribute("Id", id);
        link.setAttribute("Type", OFFICE_REL + "comments");
        link.setAttribute("Target", "comments.xml");
        relationships.getDocumentElement().appendChild(link);
        parts.put(MAIN_REL, serialize(relationships));
    }

    private static boolean hasRelationship(List<Element> links, String id) {
        return links.stream().anyMatch(link -> link.getAttribute("Id").equals(id));
    }

    private static Element markedElement(Document document, String name, String id) {
        Element element = document.createElementNS(WORD, "w:" + name);
        element.setAttributeNS(WORD, "w:id", id);
        return element;
    }

    private static Element wordChild(Element parent, String name) {
        return children(parent).stream().filter(element -> wordElement(element, name)).findFirst().orElse(null);
    }

    private static boolean wordElement(Element element, String name) {
        return WORD.equals(element.getNamespaceURI()) && name.equals(element.getLocalName());
    }

    static List<Element> children(Element parent) {
        List<Element> children = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) {
                children.add(element);
            }
        }
        return children;
    }

    private static byte[] requiredPart(Map<String, byte[]> parts, String name) throws IOException {
        byte[] bytes = parts.get(name);
        if (bytes == null) {
            throw new IOException("Nicht unterstütztes DOCX-Paket. Ein erforderlicher Bestandteil fehlt.");
        }
        return bytes;
    }

    static Map<String, byte[]> readPackage(Path path) throws IOException {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        int remaining = MAX_EXPANDED_BYTES;
        try (ZipFile zip = new ZipFile(path.toFile())) {
            if (zip.size() > MAX_PARTS) {
                throw new IOException("Das DOCX-Paket überschreitet die Prototypgrenze.");
            }
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                byte[] bytes;
                try (var stream = zip.getInputStream(entry)) {
                    bytes = stream.readNBytes(remaining + 1);
                }
                if (bytes.length > remaining || parts.putIfAbsent(entry.getName(), bytes) != null) {
                    throw new IOException("Das DOCX-Paket überschreitet die Prototypgrenze oder enthält doppelte Bestandteile.");
                }
                remaining -= bytes.length;
            }
        }
        return parts;
    }

    static void writePackage(Map<String, byte[]> parts, Path path) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue());
                zip.closeEntry();
            }
        }
    }

    static Document parse(byte[] bytes) throws IOException {
        try {
            var builder = factory().newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler());
            return builder.parse(new ByteArrayInputStream(bytes));
        } catch (ParserConfigurationException | SAXException exception) {
            throw new IOException("Ein DOCX-XML-Bestandteil ist ungültig oder nicht unterstützt.");
        }
    }

    private static Document newDocument() throws IOException {
        try {
            return factory().newDocumentBuilder().newDocument();
        } catch (ParserConfigurationException exception) {
            throw new IOException("Der DOCX-XML-Parser konnte nicht initialisiert werden.");
        }
    }

    private static DocumentBuilderFactory factory() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultNSInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory;
    }

    static byte[] serialize(Document document) throws IOException {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            TransformerFactory.newDefaultInstance().newTransformer().transform(new DOMSource(document), new StreamResult(bytes));
            return bytes.toByteArray();
        } catch (TransformerException exception) {
            throw new IOException("Ein DOCX-XML-Bestandteil konnte nicht geschrieben werden.");
        }
    }
}
