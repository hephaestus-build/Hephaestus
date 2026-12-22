package de.tum.cit.aet.hephaestus.delivery.notification.email;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.notification.reports.ProductFeedbackSubmittedEvent.Kind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EmailRendererTest extends BaseUnitTest {

    private final EmailRenderer renderer = EmailTestSupport.renderer();

    @Test
    void shouldUseWorkspaceAddressInBothEmailAlternatives() {
        var email = renderer.render(
                EmailKind.WORKSPACE_ALERT,
                Map.of(
                        "workspaceSlug",
                        "delivery-team",
                        "workspaceName",
                        "Delivery team",
                        "integration",
                        "GitHub",
                        "description",
                        "Reconnect GitHub",
                        "alert",
                        "CREDENTIAL_REVOKED",
                        "path",
                        "/admin/integrations/scm",
                        "providerUrl",
                        "",
                        "unsubscribeUrl",
                        "https://hephaestus.example/unsubscribe"));
        String link = EmailTestSupport.WEBAPP_URL + "/w/delivery-team/admin/integrations/scm";
        assertThat(email.text()).contains(link);
        assertThat(email.html()).contains(link);
    }

    @ParameterizedTest
    @EnumSource(EmailKind.class)
    void shouldRenderSubjectTextAndHtmlForEveryKind(EmailKind kind) {
        Map<String, Object> model = new HashMap<>(
                switch (kind) {
                    case TEST_MESSAGE -> Map.of();
                    case PRODUCT_FEEDBACK -> Map.of("feedbackKind", "BUG");
                    case PRODUCT_FEEDBACK_UPDATE ->
                        Map.of(
                                "updateKind",
                                "COMMENTED",
                                "issueUrl",
                                "https://github.com/example/feedback/issues/1",
                                "publicIssue",
                                true);
                    case ACCOUNT_SECURITY_CHANGED ->
                        Map.of("change", "A sign-in identity is now linked to your account.");
                    case ROLE_CHANGED ->
                        Map.of(
                                "summary",
                                "Ada Lovelace became an owner of the workspace “Delivery team”.",
                                "attribution",
                                "Grace Hopper made this change on 10 November 2026 at 14:05 UTC.",
                                "advice",
                                "If you did not expect this change, review it and change the role back.",
                                "reviewLabel",
                                "Review the workspace audit log",
                                "reviewPath",
                                "/admin/audit",
                                "workspaceSlug",
                                "delivery-team");
                    case WORKSPACE_CLOSED ->
                        Map.of(
                                "summary",
                                "The workspace “Delivery team” closed on 10 November 2026 at 14:05 UTC.",
                                "reopen",
                                "To use the workspace again, install the app again.",
                                "workspaceSlug",
                                "delivery-team");
                    case WORKSPACE_ALERT ->
                        Map.of(
                                "integration",
                                "GitHub",
                                "workspaceName",
                                "Delivery team",
                                "workspaceSlug",
                                "delivery-team",
                                "description",
                                "The installation was suspended.",
                                "alert",
                                "PROVIDER_SUSPENDED",
                                "path",
                                "/admin/settings",
                                "providerUrl",
                                "https://github.com/settings/installations");
                });
        String unsubscribeUrl = EmailTestSupport.WEBAPP_URL + "/unsubscribe?token=opaque-token";
        if (kind.optional()) model.put("unsubscribeUrl", unsubscribeUrl);
        RenderedEmail rendered = renderer.render(kind, model);
        String actionPath = switch (kind) {
            case TEST_MESSAGE -> "";
            case ACCOUNT_SECURITY_CHANGED -> "/settings";
            case ROLE_CHANGED -> "/w/delivery-team/admin/audit";
            case PRODUCT_FEEDBACK -> "/admin/feedback";
            case PRODUCT_FEEDBACK_UPDATE -> "/product-feedback";
            case WORKSPACE_ALERT, WORKSPACE_CLOSED -> "/w/delivery-team/admin/settings";
        };
        String actionUrl = EmailTestSupport.WEBAPP_URL + actionPath;
        assertThat(rendered.text()).contains(actionUrl);
        assertThat(rendered.html()).contains("href=\"" + actionUrl + "\"");
        for (var entry : model.entrySet()) {
            if (Set.of("feedbackKind", "updateKind", "alert").contains(entry.getKey())) continue;
            Object value = entry.getValue();
            if (value instanceof Boolean) continue;
            assertThat(rendered.text()).contains(value.toString());
            assertThat(rendered.html()).contains(value.toString());
        }
        if (!kind.optional()) {
            assertThat(rendered.text()).doesNotContain("/unsubscribe");
            assertThat(rendered.html()).doesNotContain("/unsubscribe");
        }

        assertThat(rendered.subject()).isNotBlank().doesNotContain("email.");
        assertThat(rendered.text()).contains(rendered.subject());
        assertThat(rendered.html())
                .startsWith("<!DOCTYPE html>")
                .contains("<html lang=\"en\"")
                .contains("<title>" + rendered.subject() + "</title>")
                .contains("role=\"presentation\"")
                .doesNotContain(" th:", "xmlns:th");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldDescribeTheProductFeedbackKind(Kind kind) {
        var rendered = renderer.render(
                EmailKind.PRODUCT_FEEDBACK,
                Map.of(
                        "feedbackKind",
                        kind.name(),
                        "unsubscribeUrl",
                        EmailTestSupport.WEBAPP_URL + "/unsubscribe?token=test"));
        String expected = switch (kind) {
            case BUG -> "Someone reported a bug";
            case IDEA -> "Someone suggested an idea";
            case FEEDBACK -> "Someone shared general feedback";
        };
        String expectedSubject = switch (kind) {
            case BUG -> "New bug report in Hephaestus";
            case IDEA -> "New idea for Hephaestus";
            case FEEDBACK -> "New product feedback in Hephaestus";
        };
        assertThat(rendered.subject()).isEqualTo(expectedSubject);
        assertThat(rendered.text()).contains(expected);
        assertThat(rendered.html()).contains(expected);
    }

    @Test
    void shouldEscapeModelValuesInHtmlButNotInText() {
        RenderedEmail rendered =
                renderer.render(EmailKind.ACCOUNT_SECURITY_CHANGED, Map.of("change", "<b>soon</b> & later"));

        assertThat(rendered.html())
                .contains("&lt;b&gt;soon&lt;/b&gt; &amp; later")
                .doesNotContain("<b>soon</b>");
        assertThat(rendered.text()).contains("<b>soon</b> & later");
    }
}
