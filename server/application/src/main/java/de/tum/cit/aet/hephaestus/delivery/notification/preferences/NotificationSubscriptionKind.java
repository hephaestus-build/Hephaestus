package de.tum.cit.aet.hephaestus.delivery.notification.preferences;

public enum NotificationSubscriptionKind {
    PRODUCT_FEEDBACK,
    PRODUCT_FEEDBACK_UPDATES,
    WORKSPACE_ALERTS;

    public boolean enabledByDefault() {
        return this == PRODUCT_FEEDBACK_UPDATES || this == WORKSPACE_ALERTS;
    }
}
