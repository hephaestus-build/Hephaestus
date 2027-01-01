package de.tum.cit.aet.hephaestus.notifications.delivery.email;

import java.util.Locale;

/**
 * Every email Hephaestus can send. The template name selects {@code templates/email/html/<name>.html},
 * {@code templates/email/text/<name>.txt} and the {@code email.<name>.subject} message; the enum
 * name is the bounded {@code kind} tag on the delivery metric.
 */
public enum EmailKind {
    WORKSPACE_ALERT("workspace-alert", true),
    /** Sent by an instance admin from the settings page to prove the relay works end to end. */
    TEST_MESSAGE("test-message", false),
    ACCOUNT_SECURITY_CHANGED("account-security-changed", false),
    /** Instance admin, or a workspace OWNER or ADMIN role, was granted or removed. */
    ROLE_CHANGED("role-changed", false),
    /** The app was uninstalled at the provider, and an owner decides what happens to the workspace's data. */
    WORKSPACE_CLOSED("workspace-closed", false),
    PRODUCT_FEEDBACK("product-feedback", true),
    PRODUCT_FEEDBACK_UPDATE("product-feedback-update", true);

    private final String templateName;
    private final boolean optional;

    EmailKind(String templateName, boolean optional) {
        this.templateName = templateName;
        this.optional = optional;
    }

    public boolean optional() {
        return optional;
    }

    public String templateName() {
        return templateName;
    }

    public String tag() {
        return name().toLowerCase(Locale.ROOT);
    }
}
