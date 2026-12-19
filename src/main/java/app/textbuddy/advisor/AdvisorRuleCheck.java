package app.textbuddy.advisor;

public record AdvisorRuleCheck(String documentName, String documentTitle, AdvisorRule rule, boolean local) {

    public AdvisorRuleCheck(AdvisorDocument document, AdvisorRule rule) {
        this(document.name(), document.title(), rule, false);
    }

    public boolean bjd() {
        return documentName == null;
    }
}
