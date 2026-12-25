package de.tum.cit.aet.hephaestus.delivery.notification.preferences;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class NotificationPreferencesExportAdapter {
    private final NotificationSubscriptionService subscriptions;

    public Preferences preferences(long accountId) {
        var preferences = subscriptions.get(accountId);
        return new Preferences(
                preferences.productFeedback(), preferences.workspaceAlerts(), preferences.productFeedbackUpdates());
    }

    public record Preferences(boolean productFeedback, boolean workspaceAlerts, boolean productFeedbackUpdates) {}
}
