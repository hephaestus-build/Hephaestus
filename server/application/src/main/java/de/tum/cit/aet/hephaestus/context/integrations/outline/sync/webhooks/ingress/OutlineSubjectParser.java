package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.context.sync.inbox.SubjectParser;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Consumer-side parser for Outline event subjects.
 *
 * <p>Input shape: {@code outline.<subscriptionId>.<event>} produced by
 * {@link OutlineSubjectKeyDeriver}. Connections checks the subscription and route
 * against the workspace of the stored event. One handler routes document and collection events off the body's event name, so the
 * parser collapses those events onto the single logical key {@link #KEY} — analogous
 * to GitHub's parser folding domain tiers — after asserting the subject is well-formed. The specific
 * event still rides the subject/dedup key for observability.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineSubjectParser implements SubjectParser {
    static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.OUTLINE, "document");

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public EventTypeKey parse(String fullSubject) {
        if (fullSubject == null || fullSubject.isBlank()) {
            throw new IllegalArgumentException("subject must not be blank");
        }
        String[] parts = fullSubject.split("\\.", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException(
                    "Outline subject must have exactly 3 components (outline.<sub>.<event>), got: " + fullSubject);
        }
        if (!"outline".equals(parts[0])) {
            throw new IllegalArgumentException("subject must start with 'outline.', got: " + fullSubject);
        }
        // The deriver replaces '.' in the event with '~'.
        String event = parts[2];
        if (!OutlineWebhookEvents.SUBSCRIBED_EVENTS.contains(event.replace('~', '.'))) {
            throw new IllegalArgumentException("Unknown Outline event");
        }
        return KEY;
    }
}
