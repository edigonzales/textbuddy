package app.textbuddy.advisor;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriUtils;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public final class AdvisorCatalog {

    private static final String METADATA_PATTERN = "classpath*:advisor/meta/*.json";
    private static final String DOCUMENT_PATTERN = "classpath:advisor/docs/%s.pdf";
    private static final Comparator<AdvisorDocument> DOCUMENT_ORDER = Comparator
            .comparingInt(AdvisorDocument::order)
            .thenComparing(AdvisorDocument::title);

    private static final Set<String> PROFILES = Set.of("RRB", "FACH", "RECHT");
    private static final Set<String> LOCAL_RULES = Set.of("ABK-01-a", "ZAHL-07-a");
    private static final Set<String> GUIDES = Set.of("Genderleitfaden", "Richtl-Gesetzestechn-A5-Stand-Januar_2019");

    private final ResourcePatternResolver resources;
    private final BjdCatalog bjd;
    private final List<AdvisorDocument> documents;

    public AdvisorCatalog(ResourcePatternResolver resources, ObjectMapper objectMapper) {
        this.resources = resources;
        this.documents = loadDocuments(objectMapper);
        this.bjd = loadBjd(objectMapper);
    }

    public Map<String, String> profiles() {
        return bjd.profiles();
    }

    List<AdvisorRuleCheck> bjdChecks(Set<String> profiles) {
        return bjd.rules().stream()
                .filter(rule -> rule.profiles().stream().anyMatch(profiles::contains))
                .map(rule -> new AdvisorRuleCheck(null, "BJD Style Guide (Entwurf)",
                        new AdvisorRule(rule.id(), rule.title(), null, rule.instruction(), null, null, List.of()),
                        rule.engine().equals("deterministic")))
                .sorted(Comparator.comparing(AdvisorRuleCheck::local).reversed())
                .toList();
    }

    private BjdCatalog loadBjd(ObjectMapper mapper) {
        Resource resource = resources.getResource("classpath:advisor/rules.yaml");
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        BjdCatalog catalog;
        try (InputStream input = resource.getInputStream()) {
            Object data = new Yaml(new SafeConstructor(options)).load(input);
            catalog = mapper.convertValue(data, BjdCatalog.class);
        } catch (IOException exception) {
            throw new UncheckedIOException("advisor/rules.yaml konnte nicht gelesen werden.", exception);
        }
        if (catalog == null || catalog.profiles() == null || !catalog.profiles().keySet().equals(PROFILES)) {
            throw new IllegalStateException("BJD profiles benötigt RRB, FACH und RECHT.");
        }
        catalog.profiles().forEach((id, title) -> requireText(title, "profiles." + id, resource));
        if (catalog.rules() == null || catalog.rules().isEmpty()) {
            throw new IllegalStateException("BJD rules fehlt.");
        }
        Set<String> ids = new HashSet<>();
        for (BjdRule rule : catalog.rules()) {
            String id = requireText(rule == null ? null : rule.id(), "rules.id", resource);
            if (!id.equals(rule.id()) || !ids.add(id)) {
                throw new IllegalStateException("Ungültige oder doppelte BJD-Regel-ID: " + id);
            }
            requireText(rule.title(), id + ".title", resource);
            requireText(rule.instruction(), id + ".instruction", resource);
            if (rule.profiles() == null || rule.profiles().isEmpty()
                    || !catalog.profiles().keySet().containsAll(rule.profiles())) {
                throw new IllegalStateException("Ungültige profiles für " + id);
            }
            if (LOCAL_RULES.contains(id) && !rule.profiles().equals(List.of("RRB"))) {
                throw new IllegalStateException("BJD-Regel " + id + " benötigt profiles [RRB].");
            }
            String engine = LOCAL_RULES.contains(id) ? "deterministic" : "llm";
            if (!engine.equals(rule.engine())) {
                throw new IllegalStateException("BJD-Regel " + id + " benötigt engine " + engine);
            }
        }
        for (String id : LOCAL_RULES) {
            if (!ids.contains(id)) throw new IllegalStateException("BJD-Regel fehlt: " + id);
        }
        return catalog;
    }

    private record BjdCatalog(Map<String, String> profiles, List<BjdRule> rules) {
    }

    private record BjdRule(String id, String title, List<String> profiles, String engine, String instruction) {
    }

    public List<AdvisorDocument> documents() {
        return documents;
    }

    public List<AdvisorDocsResponseItem> listDocuments() {
        return documents.stream()
                .map(document -> new AdvisorDocsResponseItem(
                        document.name(),
                        document.title(),
                        document.summary(),
                        document.source(),
                        "/api/advisor/doc/" + UriUtils.encodePathSegment(document.name(), StandardCharsets.UTF_8),
                        document.rules().size()
                ))
                .toList();
    }

    public Optional<AdvisorDocument> find(String name) {
        String normalized = name == null ? "" : name.trim();
        return documents.stream().filter(document -> document.name().equals(normalized)).findFirst();
    }

    public Optional<AdvisorDocumentFile> findDocument(String name) {
        String id = name == null ? "" : name.trim();
        if (!GUIDES.contains(id) && find(id).isEmpty()) return Optional.empty();
        return Optional.of(new AdvisorDocumentFile(id + ".pdf", resolveDocumentResource(id)));
    }

    private List<AdvisorDocument> loadDocuments(ObjectMapper objectMapper) {
        try {
            Resource[] metadataResources = resources.getResources(METADATA_PATTERN);
            List<AdvisorDocument> loaded = new ArrayList<>(metadataResources.length);
            Set<String> documentNames = new HashSet<>();

            for (Resource metadataResource : metadataResources) {
                AdvisorDocument metadata;
                try (InputStream input = metadataResource.getInputStream()) {
                    metadata = objectMapper.readValue(input, AdvisorDocument.class);
                } catch (IOException exception) {
                    throw new UncheckedIOException("Advisor-Metadaten konnten nicht gelesen werden: "
                            + metadataResource.getDescription(), exception);
                }
                if (metadata == null || metadata.order() < 0) {
                    throw new IllegalStateException("Ungültige Advisor-Metadaten in " + metadataResource.getDescription() + ".");
                }

                String name = requireText(metadata.name(), "name", metadataResource);
                if (!documentNames.add(name)) {
                    throw new IllegalStateException("Doppelte Advisor-Dokument-ID: " + name);
                }

                Resource pdf = resolveDocumentResource(name);
                if (!pdf.exists() || !pdf.isReadable()) {
                    throw new IllegalStateException("Advisor-PDF fehlt für Dokument '" + name + "'.");
                }

                loaded.add(new AdvisorDocument(
                        metadata.order(),
                        name,
                        requireText(metadata.title(), "title", metadataResource),
                        requireText(metadata.summary(), "summary", metadataResource),
                        requireText(metadata.source(), "source", metadataResource),
                        validateRules(metadata.rules(), metadataResource)
                ));
            }

            return loaded.stream().sorted(DOCUMENT_ORDER).toList();
        } catch (IOException exception) {
            throw new UncheckedIOException("Advisor-Metadaten konnten nicht geladen werden.", exception);
        }
    }

    private List<AdvisorRule> validateRules(List<AdvisorRule> rules, Resource resource) {
        if (rules == null || rules.isEmpty()) {
            throw new IllegalStateException("Advisor-Dokument benötigt mindestens eine Regel: " + resource.getDescription());
        }

        List<AdvisorRule> validated = new ArrayList<>(rules.size());
        Set<String> ids = new HashSet<>();

        for (AdvisorRule rule : rules) {
            if (rule == null || rule.page() == null || rule.page() <= 0) {
                throw new IllegalStateException("Ungültige Advisor-Regel in " + resource.getDescription());
            }

            String id = requireText(rule.id(), "rules.id", resource);
            if (!ids.add(id)) {
                throw new IllegalStateException("Doppelte Advisor-Regel-ID '" + id + "' in " + resource.getDescription());
            }

            List<String> matchTerms = rule.matchTerms() == null
                    ? List.of()
                    : rule.matchTerms().stream().map(String::trim).filter(StringUtils::hasText).toList();
            if (matchTerms.isEmpty()) {
                throw new IllegalStateException("Advisor-Regel benötigt matchTerms in " + resource.getDescription());
            }

            validated.add(new AdvisorRule(
                    id,
                    requireText(rule.title(), "rules.title", resource),
                    rule.page(),
                    requireText(rule.instructions(), "rules.instructions", resource),
                    requireText(rule.message(), "rules.message", resource),
                    requireText(rule.suggestion(), "rules.suggestion", resource),
                    matchTerms
            ));
        }

        return List.copyOf(validated);
    }

    private String requireText(String value, String field, Resource resource) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException("Advisor-Feld '" + field + "' fehlt in " + resource.getDescription());
        }
        return value.trim();
    }

    private Resource resolveDocumentResource(String name) {
        return resources.getResource(DOCUMENT_PATTERN.formatted(name));
    }
}
