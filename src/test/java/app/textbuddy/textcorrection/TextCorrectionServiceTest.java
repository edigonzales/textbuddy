package app.textbuddy.textcorrection;

import app.textbuddy.integration.languagetool.EmbeddedLanguageToolClient;
import app.textbuddy.integration.languagetool.LanguageToolMatch;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TextCorrectionServiceTest {

    private final EmbeddedLanguageToolClient client = mock(EmbeddedLanguageToolClient.class);
    private final TextCorrectionService service = new TextCorrectionService(client);

    @Test
    void acceptsOnlyTheExactSwissSpellingOfAdministrativeTerms() {
        String text = "🌱 BBl BBI bbl";
        String spelling = "SWISS_GERMAN_SPELLER_RULE";
        when(client.check(text, "auto")).thenReturn(List.of(
                new LanguageToolMatch(3, 3, "", "", spelling, List.of()),
                new LanguageToolMatch(3, 3, "", "", "DE_CASE", List.of()),
                new LanguageToolMatch(7, 3, "", "", spelling, List.of()),
                new LanguageToolMatch(11, 3, "", "", spelling, List.of()),
                new LanguageToolMatch(15, 3, "", "", spelling, List.of())
        ));

        CorrectionResponse response = service.correct(new CorrectionRequest(text, "auto"));
        assertThat(response.blocks()).extracting(CorrectionBlock::offset).containsExactly(3, 7, 11);
        assertThat(response.blocks().getFirst().ruleId()).isEqualTo("DE_CASE");
    }

    @Test
    void keepsTheUnpairedBracketBesideTheRecognisedFederalGazetteAbbreviation() {
        String text = "Die Unterlagen nennen den Musterbeleg BBl 2099 123).";
        var realService = new TextCorrectionService(new EmbeddedLanguageToolClient());
        var response = realService.correct(new CorrectionRequest(text, "de-CH"));
        assertThat(response.original()).isEqualTo(text);
        assertThat(response.blocks()).singleElement().satisfies(block -> {
            assertThat(block.ruleId()).isEqualTo("UNPAIRED_BRACKETS");
            assertThat(block.offset()).isEqualTo(text.indexOf(')'));
            assertThat(block.length()).isOne();
        });
    }

    @Test
    void mapsLanguageToolMatchesToCorrectionBlocks() {
        when(client.check("This is teh text.", "en-US")).thenReturn(List.of(
                new LanguageToolMatch(
                        8,
                        3,
                        "Possible spelling mistake found.",
                        "Spelling",
                        "MORFOLOGIK_RULE_EN_US",
                        List.of("the", "the", "ten")
                ),
                new LanguageToolMatch(
                        -1,
                        2,
                        "Invalid",
                        "",
                        "INVALID",
                        List.of("ignored")
                )
        ));

        CorrectionResponse response = service.correct(new CorrectionRequest("This is teh text.", "en-US"));

        assertThat(response.original()).isEqualTo("This is teh text.");
        assertThat(response.blocks()).containsExactly(
                new CorrectionBlock(
                        8,
                        3,
                        "Possible spelling mistake found.",
                        "Spelling",
                        "MORFOLOGIK_RULE_EN_US",
                        List.of("the", "ten")
                )
        );
    }

    @Test
    void preservesInsertionAndDeletionSuggestionsAtValidCharacterBoundaries() {
        when(client.check("🌱x", "de")).thenReturn(List.of(
                new LanguageToolMatch(1, 0, "", "", "UNSAFE", List.of(" ")),
                new LanguageToolMatch(2, 0, "", "", "INSERT", List.of(" ")),
                new LanguageToolMatch(2, 1, "", "", "DELETE", List.of(""))
        ));

        assertThat(service.correct(new CorrectionRequest("🌱x", "de")).blocks())
                .extracting(CorrectionBlock::replacements)
                .containsExactly(List.of(" "), List.of(""));
    }

    @Test
    void defaultsLanguageToAutoWhenBlank() {
        service.correct(new CorrectionRequest("This is teh text.", "   "));

        verify(client).check("This is teh text.", "auto");
    }

    @Test
    void skipsBlankTextWithoutCallingLanguageTool() {
        CorrectionResponse response = service.correct(new CorrectionRequest("   ", "en-US"));

        verifyNoInteractions(client);
        assertThat(response.original()).isEqualTo("   ");
        assertThat(response.blocks()).isEmpty();
    }
}
