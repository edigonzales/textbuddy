package app.textbuddy.textcorrection;

import app.textbuddy.integration.languagetool.EmbeddedLanguageToolClient;
import app.textbuddy.integration.languagetool.LanguageToolMatch;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Service
public class TextCorrectionService {

    private static final String DEFAULT_LANGUAGE = "auto";
    private static final Set<String> SWISS_ADMINISTRATIVE_TERMS = Set.of("BBl");
    private static final Comparator<LanguageToolMatch> MATCH_ORDER =
            Comparator.comparingInt(LanguageToolMatch::offset)
                    .thenComparingInt(LanguageToolMatch::length);

    private final EmbeddedLanguageToolClient languageToolClient;

    public TextCorrectionService(EmbeddedLanguageToolClient languageToolClient) {
        this.languageToolClient = languageToolClient;
    }

    public CorrectionResponse correct(CorrectionRequest request) {
        String original = request == null || request.text() == null ? "" : request.text();

        if (original.isBlank()) {
            return new CorrectionResponse(original, List.of());
        }

        String language = normalizeLanguage(request == null ? null : request.language());
        List<CorrectionBlock> blocks = languageToolClient.check(original, language).stream()
                .filter(match -> hasValidRange(match, original))
                .filter(match -> !"SWISS_GERMAN_SPELLER_RULE".equals(match.ruleId())
                        || !SWISS_ADMINISTRATIVE_TERMS.contains(
                                original.substring(match.offset(), match.offset() + match.length())))
                .sorted(MATCH_ORDER)
                .map(this::toCorrectionBlock)
                .toList();

        return new CorrectionResponse(original, blocks);
    }

    private CorrectionBlock toCorrectionBlock(LanguageToolMatch match) {
        return new CorrectionBlock(
                match.offset(),
                match.length(),
                normalizeText(match.message()),
                normalizeText(match.shortMessage()),
                normalizeText(match.ruleId()),
                match.replacements().stream()
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList()
        );
    }

    private boolean hasValidRange(LanguageToolMatch match, String original) {
        return match.offset() >= 0
                && match.offset() <= original.length()
                && match.length() >= 0
                && match.length() <= original.length() - match.offset()
                && isCharacterBoundary(original, match.offset())
                && isCharacterBoundary(original, match.offset() + match.length());
    }

    private boolean isCharacterBoundary(String text, int offset) {
        return offset == 0 || offset == text.length()
                || !Character.isSurrogatePair(text.charAt(offset - 1), text.charAt(offset));
    }

    private String normalizeLanguage(String language) {
        String candidate = normalizeText(language);
        return candidate.isEmpty() ? DEFAULT_LANGUAGE : candidate;
    }

    private String normalizeText(String value) {
        return value == null ? "" : value.trim();
    }
}
