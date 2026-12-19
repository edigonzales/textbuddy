package app.textbuddy.advisor;

import app.textbuddy.integration.llm.TextbuddyLlmClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public final class AdvisorService {

    static final int RULE_BATCH_SIZE = 3;
    static final int MAX_RULES = 20;
    static final int MAX_DOCUMENTS = 5;
    static final int MAX_FINDINGS = 20;

    private final AdvisorCatalog advisorCatalog;
    private final TextbuddyLlmClient llmClient;

    public AdvisorService(AdvisorCatalog advisorCatalog, TextbuddyLlmClient llmClient) {
        this.advisorCatalog = advisorCatalog;
        this.llmClient = llmClient;
    }

    public void validate(AdvisorValidateRequest request, AdvisorValidationStreamHandler handler) {
        String text = Objects.requireNonNullElse(request.text(), "");
        List<AdvisorRuleCheck> rules = selectedRules(request);
        if (text.isBlank() || rules.isEmpty()) {
            handler.complete(false);
            return;
        }
        int total = Math.min(rules.size(), MAX_RULES);
        Findings findings = new Findings(text, handler, rules.size() > total);
        int checked = 0;
        while (checked < total && !Thread.currentThread().isInterrupted()) {
            AdvisorRuleCheck next = rules.get(checked);
            if (next.local()) {
                switch (next.rule().id()) {
                    case "ABK-01-a" -> findings.abbreviations(next);
                    case "ZAHL-07-a" -> findings.percentages(next);
                    default -> throw new IllegalStateException("Unbekannte lokale Regel: " + next.rule().id());
                }
                checked++;
            } else {
                int end = Math.min(checked + RULE_BATCH_SIZE, total);
                List<AdvisorRuleCheck> batch = rules.subList(checked, end);
                for (AdvisorRuleMatch match : llmClient.validate(text, batch)) {
                    findings.accept(batch, match);
                }
                checked = end;
            }
            handler.progress(new AdvisorProgressEvent(checked, total));
        }
        if (!Thread.currentThread().isInterrupted()) handler.complete(findings.incomplete);
    }

    private List<AdvisorRuleCheck> selectedRules(AdvisorValidateRequest request) {
        if (request.profiles() != null) {
            Set<String> profiles = new HashSet<>(request.profiles());
            if (request.docs() != null || !profiles.contains("RRB")
                    || !advisorCatalog.profiles().keySet().containsAll(profiles)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ungültige BJD-Profilauswahl.");
            }
            return advisorCatalog.bjdChecks(profiles);
        }
        Set<String> names = documentNames(request.docs());
        validateSelectedDocuments(names);
        return advisorCatalog.documents().stream()
                .filter(document -> names.contains(document.name()))
                .flatMap(document -> document.rules().stream().map(rule -> new AdvisorRuleCheck(document, rule)))
                .toList();
    }

    public static Duration maximumValidationDuration(Duration providerTimeout) {
        int batchCount = (MAX_RULES + RULE_BATCH_SIZE - 1) / RULE_BATCH_SIZE;
        return providerTimeout.multipliedBy(batchCount).plusSeconds(10);
    }

    private static final Map<String, String> ABBREVIATIONS = Map.of(
            "z.B.", "z. B.", "d.h.", "d. h.", "u.a.", "u. a.", "i.d.R.", "i. d. R.",
            "i.S.v.", "i. S. v.", "z.Hd.", "z. Hd.", "a.a.O.", "a. a. O.", "m.w.H.", "m. w. H.");
    private static final Pattern ABBREVIATION = Pattern.compile(
            "(?U)(?<![^\\s(\\[])(" + ABBREVIATIONS.keySet().stream().map(Pattern::quote).collect(Collectors.joining("|"))
                    + ")(?=$|[\\s,;:!?\\])])");
    private static final String CITATION =
            "(?:§{1,2}|\\b(?:Art\\.|Abs\\.|lit\\.|Ziff\\.|E\\.|BGE|BGS|SR))\\h*(?:[0-9][0-9.]*[a-z]?|[a-z]\\b)";
    private static final Pattern BEFORE_ABBREVIATION = Pattern.compile(
            CITATION + "(?:\\h+(?:[A-Z]{2,6}|[0-9]+)){0,3},?\\h*\\z");
    private static final Pattern AFTER_ABBREVIATION = Pattern.compile(",?\\h*\\(?" + CITATION);
    private static final Pattern QUANTITY = Pattern.compile(
            "(?U)(?<![^\\s(\\[])[+−-]?(?:[0-9]{1,3}(?:['’][0-9]{3})++|[0-9]+)(?:[.,][0-9]+)?"
                    + "([%‰])(?=$|[\\s)\\]]|[.,;:!?](?=\\s|$|[)\\]]))");
    private static final Pattern UNPAIRED_SURROGATE = Pattern.compile("\\p{Cs}");
    private static final Pattern URL = Pattern.compile("(?iU)(?:\\b[a-z]+://|www\\.|mailto:|\\b[\\w-]+\\.[a-z]{2,}/)[^\\s«»]+");

    private static final class Findings {
        private final String text;
        private final AdvisorValidationStreamHandler handler;
        private final Map<FindingKey, AdvisorValidationEvent> emitted = new HashMap<>();
        private final BitSet protectedText = new BitSet();
        private boolean incomplete;

        Findings(String text, AdvisorValidationStreamHandler handler, boolean incomplete) {
            this.text = text;
            this.handler = handler;
            this.incomplete = incomplete;
            URL.matcher(text).results().forEach(url -> protectedText.set(url.start(), url.end()));
            int depth = 0;
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) == '«') depth++;
                if (depth > 0) {
                    protectedText.set(i);
                    if (text.charAt(i) == '»') depth--;
                }
            }
        }

        void abbreviations(AdvisorRuleCheck check) {
            var matcher = ABBREVIATION.matcher(text);
            var before = BEFORE_ABBREVIATION.matcher(text);
            var after = AFTER_ABBREVIATION.matcher(text);
            while (matcher.find()) {
                // Nur direkt angrenzende Zitierketten wie «BGE 123 IV 5 m.w.H.» schützen.
                if (before.region(Math.max(0, matcher.start() - 80), matcher.start()).find()
                        || after.region(matcher.end(), text.length()).lookingAt()) continue;
                emit(check, matcher.start(), matcher.end(), check.rule().instructions(), ABBREVIATIONS.get(matcher.group()));
            }
        }

        void percentages(AdvisorRuleCheck check) {
            var matcher = QUANTITY.matcher(text);
            while (matcher.find()) {
                emit(check, matcher.start(1), matcher.end(), check.rule().instructions(), " " + matcher.group(1));
            }
        }

        void accept(List<AdvisorRuleCheck> batch, AdvisorRuleMatch match) {
            AdvisorRuleCheck check = batch.stream()
                    .filter(candidate -> Objects.equals(candidate.documentName(), match.documentName())
                            && candidate.rule().id().equals(match.ruleId()))
                    .findFirst().orElse(null);
            if (check == null || (!check.bjd()
                    && check.rule().matchTerms().stream().noneMatch(match.matchedText()::equalsIgnoreCase))) {
                incomplete = true;
                return;
            }
            int context = uniqueOffset(text, match.excerpt());
            int relative = uniqueOffset(match.excerpt(), match.matchedText());
            if (context < 0 || relative < 0 || UNPAIRED_SURROGATE.matcher(match.matchedText()).find()
                    || (match.replacement() != null && UNPAIRED_SURROGATE.matcher(match.replacement()).find())) {
                incomplete = true;
                return;
            }
            int start = context + relative;
            emit(check, start, start + match.matchedText().length(), match.message(), match.replacement());
        }

        private void emit(AdvisorRuleCheck check, int start, int end, String message, String replacement) {
            int protectedIndex = protectedText.nextSetBit(start);
            if (check.bjd() && protectedIndex >= 0 && protectedIndex < end) {
                incomplete |= !check.local();
                return;
            }
            AdvisorRule rule = check.rule();
            FindingKey key = new FindingKey(check.documentName(), rule.id(), start, end);
            if (emitted.size() == MAX_FINDINGS && !emitted.containsKey(key)) {
                incomplete = true;
                return;
            }
            String matched = text.substring(start, end);
            if (check.bjd() && !check.local() && replacement != null
                    && (matched.codePoints().anyMatch(Character::isDigit) || replacement.codePoints().anyMatch(Character::isDigit))) {
                replacement = null;
            }
            String reference = check.bjd() ? null : "/api/advisor/doc/"
                    + UriUtils.encodePathSegment(check.documentName(), StandardCharsets.UTF_8) + "#page=" + rule.page();
            AdvisorValidationEvent event = new AdvisorValidationEvent(
                    check.documentTitle(), rule.id(), rule.title(), rule.page(), message, matched,
                    excerptAround(text, start, end), matched.equals(replacement) ? null : replacement, reference, start, end);
            AdvisorValidationEvent previous = emitted.putIfAbsent(key, event);
            if (previous == null) handler.validation(event);
            else incomplete |= !previous.equals(event);
        }
    }

    private static int uniqueOffset(String text, String fragment) {
        int first = text.indexOf(fragment);
        return first >= 0 && text.indexOf(fragment, first + 1) < 0 ? first : -1;
    }

    private void validateSelectedDocuments(Set<String> selectedDocuments) {
        if (selectedDocuments.size() > MAX_DOCUMENTS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Höchstens " + MAX_DOCUMENTS + " Advisor-Dokumente sind erlaubt.");
        }
        for (String name : selectedDocuments) {
            if (advisorCatalog.find(name).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Advisor-Dokument ist unbekannt.");
            }
        }
    }

    private Set<String> documentNames(List<String> names) {
        if (names == null) return Set.of();
        return names.stream().filter(Objects::nonNull).map(String::trim).filter(value -> !value.isBlank())
                .collect(Collectors.toSet());
    }

    private static String excerptAround(String text, int start, int end) {
        int from = Math.max(0, start - 40);
        int to = Math.min(text.length(), end + 40);
        if (from > 0 && Character.isLowSurrogate(text.charAt(from))) from--;
        if (to < text.length() && Character.isLowSurrogate(text.charAt(to))) to++;
        return (from > 0 ? "…" : "") + text.substring(from, to) + (to < text.length() ? "…" : "");
    }

    private record FindingKey(String documentName, String ruleId, int start, int end) {
    }
}
