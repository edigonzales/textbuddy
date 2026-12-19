package app.textbuddy.web.page;

import app.textbuddy.advisor.AdvisorCatalog;
import app.textbuddy.config.TextbuddyProperties;
import app.textbuddy.document.DocumentImportFormatCatalog;
import app.textbuddy.web.i18n.UiMessageCatalog;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.security.web.csrf.CsrfToken;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Locale;
import java.util.Map;

@Controller
public class HomeController {

    private final DocumentImportFormatCatalog documentImportFormatCatalog;
    private final AdvisorCatalog advisorCatalog;
    private final HomeAuthSupport homeAuthSupport;
    private final UiMessageCatalog uiMessageCatalog;
    private final ObjectMapper objectMapper;
    private final int maxTextLength;

    public HomeController(
            DocumentImportFormatCatalog documentImportFormatCatalog,
            AdvisorCatalog advisorCatalog,
            HomeAuthSupport homeAuthSupport,
            UiMessageCatalog uiMessageCatalog,
            ObjectMapper objectMapper,
            TextbuddyProperties properties
    ) {
        this.documentImportFormatCatalog = documentImportFormatCatalog;
        this.advisorCatalog = advisorCatalog;
        this.homeAuthSupport = homeAuthSupport;
        this.uiMessageCatalog = uiMessageCatalog;
        this.objectMapper = objectMapper;
        this.maxTextLength = properties.getInput().getMaxTextLength();
    }

    @GetMapping("/")
    public String home(
            Model model,
            Authentication authentication,
            Locale locale,
            HttpServletRequest request
    ) {
        Locale uiLocale = uiMessageCatalog.normalizeUiLocale(locale);
        Map<String, String> messages = uiMessageCatalog.resolve(uiLocale);
        HomeAuthModel auth = homeAuthSupport.resolve(authentication, (key) -> messages.getOrDefault(key, key));
        String uiMessagesJson = toJson(messages);
        CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());

        model.addAttribute("page", new HomePageModel(
                messages.getOrDefault("home.meta.title", "Textbuddy Workspace"),
                auth,
                maxTextLength,
                advisorCatalog.profiles(),
                documentImportFormatCatalog.labels(),
                documentImportFormatCatalog.acceptAttribute(),
                uiLocale.getLanguage(),
                uiLocale.toLanguageTag(),
                uiMessagesJson,
                csrfToken == null ? "" : csrfToken.getParameterName(),
                csrfToken == null ? "" : csrfToken.getHeaderName(),
                csrfToken == null ? "" : csrfToken.getToken(),
                messages
        ));
        return "pages/home";
    }

    private String toJson(Map<String, String> messages) {
        try {
            return objectMapper.writeValueAsString(messages);
        } catch (JacksonException exception) {
            throw new IllegalStateException("UI-Texte konnten nicht serialisiert werden.", exception);
        }
    }
}
