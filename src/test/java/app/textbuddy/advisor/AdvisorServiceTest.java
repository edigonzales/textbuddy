package app.textbuddy.advisor;

import app.textbuddy.integration.llm.TextbuddyLlmClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.ObjectMapper;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdvisorServiceTest {

    private static final AdvisorCatalog BJD = new AdvisorCatalog(new PathMatchingResourcePatternResolver(), new ObjectMapper());

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "RRB | TOV-01 TOV-02 TOV-04 TOV-05",
            "RRB FACH | TOV-01 TOV-02 TOV-04 TOV-05 FACH-02-a FACH-04",
            "RRB RECHT | TOV-01 TOV-02 TOV-04 TOV-05 RECHT-02 RECHT-03",
            "RECHT RRB FACH RRB | TOV-01 TOV-02 TOV-04 TOV-05 FACH-02-a FACH-04 RECHT-02 RECHT-03"
    })
    void sendsOnlySelectedLlmRulesInCatalogOrder(String profiles, String ids) {
        List<String> requested = new ArrayList<>();
        TextbuddyLlmClient client = mock(TextbuddyLlmClient.class);
        when(client.validate(anyString(), anyList())).thenAnswer(invocation -> {
            List<AdvisorRuleCheck> batch = invocation.getArgument(1);
            assertThat(batch).hasSizeBetween(1, 3);
            batch.forEach(check -> requested.add(check.rule().id()));
            return List.of();
        });
        RecordingHandler handler = new RecordingHandler();
        new AdvisorService(BJD, client).validate(new AdvisorValidateRequest(
                "Der Anteil beträgt z.B. 25%.", null, List.of(profiles.split(" "))), handler);
        assertThat(requested).containsExactly(ids.split(" "));
        assertThat(handler.validations).extracting(AdvisorValidationEvent::ruleId, AdvisorValidationEvent::replacement)
                .containsExactly(tuple("ABK-01-a", "z. B."), tuple("ZAHL-07-a", " %"));
        int total = requested.size() + 2;
        assertThat(handler.progress).startsWith(new AdvisorProgressEvent(1, total), new AdvisorProgressEvent(2, total),
                new AdvisorProgressEvent(5, total)).endsWith(new AdvisorProgressEvent(total, total));
        assertThat(handler.completions).containsExactly(false);
    }

    @Test
    void rejectsMixedUnknownOrMissingBaseProfiles() {
        AdvisorService service = new AdvisorService(BJD, mock(TextbuddyLlmClient.class));
        for (AdvisorValidateRequest request : List.of(
                new AdvisorValidateRequest("Text", null, List.of()),
                new AdvisorValidateRequest("Text", null, List.of("FACH")),
                new AdvisorValidateRequest("Text", null, List.of("RRB", "OTHER")),
                new AdvisorValidateRequest("Text", List.of("schreibweisungen"), List.of("RRB")))) {
            assertThatThrownBy(() -> service.validate(request, new RecordingHandler()))
                    .isInstanceOf(ResponseStatusException.class);
        }
    }

    @Test
    void checksExactOriginalAbbreviationsAndOnlyTheUnitSymbolAfterEmojiAndLf() {
        String text = "📄 Art. 3 i.S.v. § 4\n«z.B. 2‰» z.B. d.h. u.a. i.d.R. i.S.v. z.Hd. a.a.O. m.w.H.\n2‰ −12.5% +3,5%.";
        RecordingHandler handler = bjd(text);
        assertThat(handler.validations).extracting(AdvisorValidationEvent::matchedText).containsExactly(
                "z.B.", "d.h.", "u.a.", "i.d.R.", "i.S.v.", "z.Hd.", "a.a.O.", "m.w.H.", "‰", "%", "%");
        assertThat(handler.validations).extracting(AdvisorValidationEvent::replacement).containsExactly(
                "z. B.", "d. h.", "u. a.", "i. d. R.", "i. S. v.", "z. Hd.", "a. a. O.", "m. w. H.", " ‰", " %", " %");
        assertThat(handler.validations.getFirst().start()).isEqualTo(text.lastIndexOf("z.B."));
        assertThat(handler.validations.get(8).start()).isEqualTo(text.lastIndexOf('‰'));
        assertThat(handler.validations).allSatisfy(event -> {
            assertThat(text.substring(event.start(), event.end())).isEqualTo(event.matchedText());
            assertThat(event.documentTitle()).isEqualTo("BJD Style Guide (Entwurf)");
            assertThat(event.page()).isNull();
            assertThat(event.referenceUrl()).isNull();
        });
        assertThat(handler.completions).containsExactly(false);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "z. B. z.\u00a0B. z.\u202fB. 2 ‰ 12.5\u00a0% 3\u202f%",
            "xyz.B. Z.B. z.b. z.B.xyz a-z.B. _u.a.",
            "Art. 3 Abs. 2 i.S.v. § 4",
            "https://example.org/a%20b https://example.org/(z.B.) www.test.ch/(25%) test.org/(z.B.)",
            "ID-12% version1.2% 10%20 25%abc 4%% 3.4.5% 22%_abc 1/2% 2‰x",
            "«z.B. «d.h.» 12%» «u.a. 2‰"
    })
    void skipsProtectedAmbiguousAndAlreadyCorrectLocalForms(String text) {
        RecordingHandler handler = bjd(text);
        assertThat(handler.validations).isEmpty();
        assertThat(handler.completions).containsExactly(false);
    }

    @Test
    void protectsCitationChainsButKeepsIndependentAbbreviationsInTheSameParagraph() {
        String text = "Art. 3\nu.a. Fälle. Art. 3 regelt die Frist; die Kosten betragen z.B. 100 Franken. "
                + "Gemäss Art. 2 Abs. 1 lit. a i.S.v. § 4, BGE 123 IV 5 m.w.H. und a.a.O., E. 3.";
        RecordingHandler handler = bjd(text);
        assertThat(handler.validations).extracting(AdvisorValidationEvent::matchedText).containsExactly("u.a.", "z.B.");
    }

    @Test
    void preservesSwissNumberGroupingAndSkipsMalformedGroups() {
        String text = "Es sind 1'250%, −1’234’567,8‰ und 12'34%.";
        RecordingHandler handler = bjd(text);
        assertThat(handler.validations).extracting(AdvisorValidationEvent::start, AdvisorValidationEvent::replacement)
                .containsExactly(tuple(text.indexOf('%'), " %"), tuple(text.indexOf('‰'), " ‰"));
    }

    @Test
    void verifiesFreeLlmFindingsAndPreservesHintsAndDeletions() {
        String text = "📄\n«toll» Sehr toll. Wir prüfen 25%.";
        RecordingHandler handler = bjd(text,
                new AdvisorRuleMatch(null, "TOV-01", "toll", "Sehr toll.", "Prüfen", "gut"),
                new AdvisorRuleMatch(null, "TOV-01", "Sehr ", "Sehr toll.", "Prüfen", ""),
                new AdvisorRuleMatch(null, "TOV-02", "Wir", "Wir prüfen", "Prüfen", null),
                new AdvisorRuleMatch(null, "TOV-04", "25%", "25%", "Prüfen", "50%"));
        assertThat(handler.validations).extracting(AdvisorValidationEvent::replacement).containsExactly(" %", "gut", "", null, null);
        assertThat(handler.validations.get(1).start()).isEqualTo(text.lastIndexOf("toll"));
        assertThat(handler.validations.get(1).ruleTitle()).isEqualTo("Institutionelle Sachlichkeit");
        assertThat(handler.completions).containsExactly(false);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "TOV-05 | Klar | Klar", "OTHER | Klar | Klar", "ABK-01-a | Klar | Klar",
            "TOV-01 | toll | toll", "TOV-01 | toll | «toll»", "TOV-01 | ar «t | Klar «toll»",
            "TOV-01 | test | https://test.org"
    })
    void rejectsWrongBatchAmbiguousOrProtectedLlmMatches(String id, String match, String excerpt) {
        RecordingHandler handler = bjd("Klar «toll» toll https://test.org",
                new AdvisorRuleMatch(null, id, match, excerpt, "Prüfen", "anders"));
        assertThat(handler.validations).isEmpty();
        assertThat(handler.completions).containsExactly(true);
    }

    @Test
    void rejectsSplitSurrogatePairsInFreeMatchesAndReplacements() {
        RecordingHandler handler = bjd("📄 Text",
                new AdvisorRuleMatch(null, "TOV-01", "\uD83D", "📄", "Prüfen", ""),
                new AdvisorRuleMatch(null, "TOV-02", "Text", "Text", "Prüfen", "\uDCC4"),
                new AdvisorRuleMatch(null, "TOV-04", "📄", "📄", "Prüfen", "Dokument"));
        assertThat(handler.validations).extracting(AdvisorValidationEvent::matchedText).containsExactly("📄");
        assertThat(handler.completions).containsExactly(true);
    }

    @Test
    void localAndLlmFindingsShareOneLimit() {
        RecordingHandler handler = bjd("2% ".repeat(20) + "toll",
                new AdvisorRuleMatch(null, "TOV-01", "toll", "toll", "Prüfen", "gut"));
        assertThat(handler.validations).hasSize(20).extracting(AdvisorValidationEvent::matchedText).containsOnly("%");
        assertThat(handler.completions).containsExactly(true);
    }

    private static RecordingHandler bjd(String text, AdvisorRuleMatch... matches) {
        TextbuddyLlmClient client = mock(TextbuddyLlmClient.class);
        when(client.validate(anyString(), anyList())).thenReturn(List.of(matches)).thenReturn(List.of());
        RecordingHandler handler = new RecordingHandler();
        new AdvisorService(BJD, client).validate(new AdvisorValidateRequest(text, null, List.of("RRB")), handler);
        return handler;
    }

    @Test
    void streamBudgetCoversAllProviderBatchesAndMargin() {
        assertThat(AdvisorService.maximumValidationDuration(Duration.ofSeconds(30)))
                .isEqualTo(Duration.ofSeconds(220));
    }

    @Test
    void validateSplitsSelectedRulesIntoSmallBatchesAndStreamsMatches() {
        AdvisorCatalog catalog = catalog(
                document("doc-a", "Dokument A", 1, List.of(
                        rule("rule-1", 3, List.of("downloaden")),
                        rule("rule-2", 4, List.of("meeting"))
                )),
                document("doc-b", "Dokument B", 2, List.of(
                        rule("rule-3", 7, List.of("email")),
                        rule("rule-4", 8, List.of("per sofort")),
                        rule("rule-5", 10, List.of("beiliegend"))
                )),
                document("doc-c", "Dokument C", 3, List.of(
                        rule("rule-6", 12, List.of("buerger"))
                ))
        );
        List<List<String>> requestedBatches = new ArrayList<>();
        TextbuddyLlmClient llmClient = mock(TextbuddyLlmClient.class);
        when(llmClient.validate(anyString(), anyList())).thenAnswer(invocation -> {
            List<AdvisorRuleCheck> ruleChecks = invocation.getArgument(1);
            requestedBatches.add(ruleChecks.stream()
                    .map(ruleCheck -> ruleCheck.documentName() + "::" + ruleCheck.rule().id())
                    .toList());

            return ruleChecks.stream()
                    .filter(ruleCheck -> ruleCheck.rule().id().equals("rule-1") || ruleCheck.rule().id().equals("rule-4"))
                    .map(ruleCheck -> new AdvisorRuleMatch(
                            ruleCheck.documentName(),
                            ruleCheck.rule().id(),
                            ruleCheck.rule().id().equals("rule-1") ? "downloaden" : "per sofort",
                            ruleCheck.rule().matchTerms().getFirst(),
                            "Verständlicher formulieren.",
                            ruleCheck.rule().id().equals("rule-1") ? "herunterladen" : "ab sofort"
                    ))
                    .toList();
        });
        AdvisorService service = new AdvisorService(catalog, llmClient);
        RecordingHandler handler = new RecordingHandler();

        service.validate(
                new AdvisorValidateRequest("Bitte downloaden Sie das Formular per sofort.", List.of("doc-a", "doc-b"), null),
                handler
        );

        assertThat(requestedBatches).containsExactly(
                List.of("doc-a::rule-1", "doc-a::rule-2", "doc-b::rule-3"),
                List.of("doc-b::rule-4", "doc-b::rule-5")
        );
        assertThat(handler.validations)
                .extracting(AdvisorValidationEvent::start, AdvisorValidationEvent::end, AdvisorValidationEvent::replacement)
                .containsExactly(
                        tuple(6, 16, "herunterladen"),
                        tuple(34, 44, "ab sofort")
                );
        assertThat(handler.progress).containsExactly(
                new AdvisorProgressEvent(3, 5),
                new AdvisorProgressEvent(5, 5)
        );
        assertThat(handler.validations)
                .extracting(AdvisorValidationEvent::referenceUrl)
                .containsExactly(
                        "/api/advisor/doc/doc-a#page=3",
                        "/api/advisor/doc/doc-b#page=8"
                );
        assertThat(handler.completions).containsExactly(false);
    }

    @Test
    void validateCompletesWithoutCallingLlmWhenNoTextOrDocumentsArePresent() {
        List<List<String>> requestedBatches = new ArrayList<>();
        TextbuddyLlmClient llmClient = mock(TextbuddyLlmClient.class);
        when(llmClient.validate(anyString(), anyList())).thenAnswer(invocation -> {
            List<AdvisorRuleCheck> ruleChecks = invocation.getArgument(1);
            requestedBatches.add(ruleChecks.stream().map(check -> check.rule().id()).toList());
            return List.of();
        });
        AdvisorService service = new AdvisorService(
                catalog(document("doc-a", "Dokument A", 1, List.of(rule("rule-1", 3, List.of("downloaden"))))),
                llmClient
        );
        RecordingHandler handler = new RecordingHandler();

        service.validate(new AdvisorValidateRequest("   ", List.of(), null), handler);

        assertThat(requestedBatches).isEmpty();
        assertThat(handler.validations).isEmpty();
        assertThat(handler.completions).containsExactly(false);
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 21})
    void reportsIncompleteOnlyWhenTheRuleLimitIsExceeded(int ruleCount) {
        List<AdvisorRule> rules = new ArrayList<>();

        for (int index = 1; index <= ruleCount; index += 1) {
            rules.add(rule("rule-" + index, index, List.of("term-" + index)));
        }

        AdvisorCatalog catalog = catalog(document("doc-a", "Dokument A", 1, rules));
        List<Integer> requestedBatchSizes = new ArrayList<>();
        TextbuddyLlmClient llmClient = mock(TextbuddyLlmClient.class);
        when(llmClient.validate(anyString(), anyList())).thenAnswer(invocation -> {
            List<AdvisorRuleCheck> ruleChecks = invocation.getArgument(1);
            requestedBatchSizes.add(ruleChecks.size());
            return List.of();
        });
        AdvisorService service = new AdvisorService(catalog, llmClient);
        RecordingHandler handler = new RecordingHandler();

        service.validate(new AdvisorValidateRequest("Text", List.of("doc-a"), null), handler);

        assertThat(requestedBatchSizes).containsExactly(3, 3, 3, 3, 3, 3, 2);
        assertThat(handler.validations).isEmpty();
        assertThat(handler.completions).containsExactly(ruleCount > 20);
    }

    @Test
    void verifiesTheRepeatedTermUsingItsExactContextAndUtf16Offsets() {
        String text = "📄 Bitte downloaden.\nDann downloaden!";
        RecordingHandler handler = validateMatches(text, List.of(
                match("rule-1", "downloaden", "Dann downloaden!", "  erneut herunterladen\n")));

        assertThat(handler.validations).singleElement().satisfies(event -> {
            assertThat(event.start()).isEqualTo(text.lastIndexOf("downloaden"));
            assertThat(text.substring(event.start(), event.end())).isEqualTo("downloaden");
            assertThat(event.replacement()).isEqualTo("  erneut herunterladen\n");
        });
        assertThat(handler.completions).containsExactly(false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"downloaden", "…downloaden!", "downloaden. Dann downloaden!", "📄"})
    void reportsIncompleteWhenAReportedContextDoesNotIdentifyOneOccurrence(String excerpt) {
        RecordingHandler handler = validateMatches("📄 downloaden. Dann downloaden!", List.of(
                match("rule-1", "downloaden", excerpt, "herunterladen")));

        assertThat(handler.validations).isEmpty();
        assertThat(handler.completions).containsExactly(true);
    }

    @Test
    void reportsIncompleteForAFindingOutsideItsBatchOrCanonicalTerms() {
        for (AdvisorRuleMatch finding : List.of(
                match("rule-4", "downloaden", "downloaden", "herunterladen"),
                match("unknown", "downloaden", "downloaden", "herunterladen"),
                match("rule-1", "Bitte", "Bitte", "Jetzt"))) {
            RecordingHandler handler = validateMatches("Bitte downloaden.", List.of(finding));
            assertThat(handler.validations).isEmpty();
            assertThat(handler.completions).containsExactly(true);
        }
    }

    @Test
    void deduplicatesIdenticalFindingsAndReportsConflictingReplacements() {
        AdvisorRuleMatch finding = match("rule-1", "downloaden", "downloaden", "herunterladen");
        RecordingHandler duplicate = validateMatches("Bitte downloaden.", List.of(finding, finding));
        assertThat(duplicate.validations).hasSize(1);
        assertThat(duplicate.completions).containsExactly(false);

        RecordingHandler conflict = validateMatches("Bitte downloaden.", List.of(finding,
                match("rule-1", "downloaden", "downloaden", "speichern")));
        assertThat(conflict.validations).hasSize(1);
        assertThat(conflict.completions).containsExactly(true);
    }

    @Test
    void preservesOverlappingFindingsFromDifferentRulesAndTheirReplacementSemantics() {
        RecordingHandler handler = validateMatches("Bitte downloaden.", List.of(
                match("rule-1", "downloaden", "downloaden", ""),
                match("rule-2", "downloaden", "downloaden", null),
                match("rule-3", "downloaden", "downloaden", "downloaden")));

        assertThat(handler.validations).extracting(AdvisorValidationEvent::replacement).containsExactly("", null, null);
        assertThat(handler.completions).containsExactly(false);
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 21})
    void reportsIncompleteOnlyWhenTheFindingLimitIsExceeded(int count) {
        List<AdvisorRuleMatch> matches = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            String sentence = "(%d) downloaden.".formatted(i);
            text.append(sentence).append(' ');
            matches.add(match("rule-1", "downloaden", sentence, "herunterladen"));
        }
        matches.add(matches.getFirst());
        RecordingHandler handler = validateMatches(text.toString(), matches);

        assertThat(handler.validations).hasSize(20);
        assertThat(handler.completions).containsExactly(count > 20);
    }

    @Test
    void validateRejectsMoreThanFiveSelectedDocuments() {
        AdvisorService service = new AdvisorService(mock(AdvisorCatalog.class), mock(TextbuddyLlmClient.class));

        assertThatThrownBy(() -> service.validate(
                new AdvisorValidateRequest("Text", List.of("a", "b", "c", "d", "e", "f"), null),
                new RecordingHandler()
        )).isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode().value()).isEqualTo(400));
    }

    private static RecordingHandler validateMatches(String text, List<AdvisorRuleMatch> matches) {
        AdvisorCatalog catalog = catalog(document("doc-a", "Dokument A", 1, List.of(
                rule("rule-1", 1, List.of("downloaden")), rule("rule-2", 2, List.of("downloaden")),
                rule("rule-3", 3, List.of("downloaden")), rule("rule-4", 4, List.of("downloaden"))
        )));
        TextbuddyLlmClient llmClient = mock(TextbuddyLlmClient.class);
        when(llmClient.validate(anyString(), anyList())).thenReturn(matches).thenReturn(List.of());
        RecordingHandler handler = new RecordingHandler();
        new AdvisorService(catalog, llmClient).validate(new AdvisorValidateRequest(text, List.of("doc-a"), null), handler);
        return handler;
    }

    private static AdvisorRuleMatch match(String rule, String matchedText, String excerpt, String replacement) {
        return new AdvisorRuleMatch("doc-a", rule, matchedText, excerpt, "Bitte prüfen.", replacement);
    }

    private static AdvisorCatalog catalog(AdvisorDocument... documents) {
        List<AdvisorDocument> values = List.of(documents);
        AdvisorCatalog catalog = mock(AdvisorCatalog.class);
        when(catalog.documents()).thenReturn(values);
        for (AdvisorDocument document : values) {
            when(catalog.find(document.name())).thenReturn(java.util.Optional.of(document));
        }
        return catalog;
    }

    private static AdvisorDocument document(String name, String title, int order, List<AdvisorRule> rules) {
        return new AdvisorDocument(
                order,
                name,
                title,
                "Zusammenfassung",
                "Quelle",
                rules
        );
    }

    private static AdvisorRule rule(String id, int page, List<String> matchTerms) {
        return new AdvisorRule(
                id,
                "Regel " + id,
                page,
                "Pruefanweisung",
                "Hinweis fuer " + id,
                "Empfehlung fuer " + id,
                matchTerms
        );
    }

    private static final class RecordingHandler implements AdvisorValidationStreamHandler {

        private final List<AdvisorValidationEvent> validations = new ArrayList<>();
        private final List<AdvisorProgressEvent> progress = new ArrayList<>();
        private final List<Boolean> completions = new ArrayList<>();

        @Override
        public void validation(AdvisorValidationEvent event) {
            validations.add(event);
        }

        @Override
        public void progress(AdvisorProgressEvent event) {
            progress.add(event);
        }

        @Override
        public void complete(boolean incomplete) {
            completions.add(incomplete);
        }
    }
}
