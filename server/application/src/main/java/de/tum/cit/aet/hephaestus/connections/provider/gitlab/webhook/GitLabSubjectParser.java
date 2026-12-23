package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabEventType;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Consumer-side parser for GitLab event subjects.
 *
 * <p>Input shape: {@code gitlab.?connection.<connectionId>.<event>} produced by
 * {@link GitLabSubjectKeyDeriver#deriveConnectionSubject}. The connection id is passthrough: route admission resolves
 * it. The event token becomes the {@link EventTypeKey#eventType()} verbatim.
 *
 * <p>Unlike GitHub, GitLab has no domain-tier prefix on the eventType — its event-type
 * space is flat.
 */
@Component
public class GitLabSubjectParser implements SubjectParser {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public String unhandledEventLabel(String eventToken) {
        GitLabEventType type = GitLabEventType.fromString(eventToken);
        return type == null ? "other" : type.getValue();
    }

    @Override
    public EventTypeKey parse(@Nullable String fullSubject) {
        if (fullSubject == null || fullSubject.isBlank()) {
            throw new IllegalArgumentException("subject must not be blank");
        }
        String[] parts = fullSubject.split("\\.", -1);
        if (parts.length != 4) {
            throw new IllegalArgumentException(
                    "GitLab subject must have exactly 4 components (gitlab.?connection.<id>.<event>), got: "
                            + fullSubject);
        }
        if (!GitLabWebhookRoute.owns(fullSubject)) {
            throw new IllegalArgumentException("subject must start with 'gitlab.?connection.', got: " + fullSubject);
        }
        String event = parts[3];
        if (event.isBlank()) {
            throw new IllegalArgumentException("GitLab subject event component is blank: " + fullSubject);
        }
        return new EventTypeKey(IntegrationKind.GITLAB, event);
    }
}
