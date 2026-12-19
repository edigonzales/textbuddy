package app.textbuddy.advisor;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdvisorCatalogTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "TOV-02 | TOV-01 | TOV-01",
            "title: Institutionelle Sachlichkeit | title: '' | TOV-01.title",
            "instruction: >- | missing: >- | instruction",
            "RRB: Regierungsratsbeschluss | NEW: Anderes | profiles",
            "[FACH] | [NEW] | profiles",
            "[RRB] | [FACH] | ABK-01-a",
            "[RECHT] | [] | profiles",
            "engine: llm | engine: unknown | engine",
            "engine: deterministic | engine: llm | ABK-01-a",
            "engine: llm | engine: deterministic | TOV-01",
            "ZAHL-07-a | OTHER | OTHER"
    })
    void rejectsInvalidBjdRulesAtStartup(String original, String changed, String field) throws IOException {
        String yaml = new ClassPathResource("advisor/rules.yaml").getContentAsString(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> catalogWith(yaml.replace(original, changed))).hasMessageContaining(field);
    }

    @Test
    void loadsAdditionalLlmRuleWithTwoMatchingProfilesOnlyOnce() throws IOException {
        String yaml = new ClassPathResource("advisor/rules.yaml").getContentAsString(StandardCharsets.UTF_8);
        AdvisorCatalog catalog = catalogWith(yaml + """
                  - id: NEW
                    title: Beispiel
                    profiles: [FACH, RECHT]
                    engine: llm
                    instruction: Prüfen
                """);
        assertThat(catalog.bjdChecks(Set.of("RRB", "FACH", "RECHT")))
                .hasSize(11).last().satisfies(check -> {
                    assertThat(check.rule().id()).isEqualTo("NEW");
                    assertThat(check.local()).isFalse();
                });
    }

    private AdvisorCatalog catalogWith(String yaml) {
        return new AdvisorCatalog(new PathMatchingResourcePatternResolver() {
            @Override
            public Resource getResource(String location) {
                return location.equals("classpath:advisor/rules.yaml")
                        ? new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)) : super.getResource(location);
            }
        }, new ObjectMapper());
    }

    @Test
    void loadsOrderedDocumentsOnceAndResolvesPdfResources() throws IOException {
        AdvisorCatalog catalog = new AdvisorCatalog(
                new PathMatchingResourcePatternResolver(),
                new ObjectMapper()
        );

        List<AdvisorDocument> documents = catalog.documents();
        Optional<AdvisorDocumentFile> documentFile = catalog.findDocument("schreibweisungen");

        assertThat(documents)
                .hasSize(5)
                .extracting(AdvisorDocument::name)
                .containsExactly(
                        "empfehlungen-anglizismen-maerz-2020",
                        "leitfaden_geschlechtergerechte_sprache_3aufl",
                        "rechtschreibleitfaden-2017",
                        "schreibweisungen",
                        "merkblatt_behoerdenbriefe"
                );

        assertThat(documents)
                .extracting(document -> document.rules().size())
                .containsOnly(2);
        assertThat(documents.getFirst().rules())
                .extracting(AdvisorRule::id)
                .containsExactly("downloaden-statt-herunterladen", "meeting-und-feedback-pruefen");
        assertThat(documents)
                .flatExtracting(AdvisorDocument::rules)
                .extracting(AdvisorRule::page)
                .containsOnly(1);

        assertThat(documentFile).isPresent();
        assertThat(documentFile.orElseThrow().fileName()).isEqualTo("schreibweisungen.pdf");
        Resource pdf = documentFile.orElseThrow().resource();
        assertThat(pdf.exists()).isTrue();
        assertThat(pdf.isReadable()).isTrue();
        assertThat(pdf.contentLength()).isGreaterThan(10_000L);
        byte[] pdfBytes = pdf.getContentAsByteArray();
        assertThat(new String(pdfBytes, 0, 8, StandardCharsets.US_ASCII)).isEqualTo("%PDF-1.4");
        assertThat(new String(pdfBytes, pdfBytes.length - 6, 6, StandardCharsets.US_ASCII))
                .contains("%%EOF");
    }
}
