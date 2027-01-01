package de.tum.cit.aet.hephaestus.notifications.delivery.email;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.platform.web.ApplicationProperties;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/** Renders a subject and text/HTML alternatives from one model, using the shared Thymeleaf engine. */
@Component
public class EmailRenderer {

    public static final Locale LOCALE = Locale.ENGLISH;

    private final ITemplateEngine templateEngine;
    private final MessageSource messages;
    private final ApplicationProperties applicationProperties;
    private final WorkspaceAddress addresses;

    public EmailRenderer(
            ITemplateEngine templateEngine,
            MessageSource messages,
            ApplicationProperties applicationProperties,
            WorkspaceAddress addresses) {
        this.templateEngine = templateEngine;
        this.messages = messages;
        this.applicationProperties = applicationProperties;
        this.addresses = addresses;
    }

    public RenderedEmail render(EmailKind kind, Map<String, Object> model) {
        Map<String, Object> variables = new HashMap<>(model);
        variables.put("webappUrl", applicationProperties.webapp().url());
        if (model.get("workspaceSlug") instanceof String slug) {
            variables.put("workspaceAddress", addresses.of(slug));
        }
        String subjectKey = "email." + kind.templateName() + ".subject";
        if (kind == EmailKind.PRODUCT_FEEDBACK) {
            subjectKey += "." + model.get("feedbackKind");
        }
        if (kind == EmailKind.PRODUCT_FEEDBACK_UPDATE) {
            subjectKey += "." + model.get("updateKind");
        }
        if (kind == EmailKind.WORKSPACE_ALERT) {
            subjectKey += "." + model.get("alert");
        }
        Object[] arguments = switch (kind) {
            case PRODUCT_FEEDBACK_UPDATE -> new Object[] {model.getOrDefault("detail", "")};
            case WORKSPACE_ALERT -> new Object[] {model.get("integration"), model.get("workspaceName")};
            default -> null;
        };
        String subject = messages.getMessage(subjectKey, arguments, LOCALE);
        variables.put("subject", subject);
        Context context = new Context(LOCALE, variables);
        String text = templateEngine.process("email/text/" + kind.templateName(), context);
        String html = templateEngine.process("email/html/" + kind.templateName(), context);
        return new RenderedEmail(subject, text, html);
    }
}
