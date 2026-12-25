package de.tum.cit.aet.hephaestus.delivery.scm.feedback;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Gives the place of a message only while the workspace has the connection that the message was made for. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmFeedbackTargetResolver {
    private final SourceConnections connections;

    public String serverUrl(FeedbackTarget target, IntegrationKind provider) {
        return connection(target, provider).serverUrl();
    }

    public String subject(FeedbackTarget target, IntegrationKind provider) {
        connection(target, provider);
        return target.reachable().subject();
    }

    /** The provider's own ID of the work at {@link #subject}, so that a writer can prove the number still names it. */
    public long nativeId(FeedbackTarget target, IntegrationKind provider) {
        connection(target, provider);
        return target.reachable().nativeId();
    }

    private SourceConnection connection(FeedbackTarget target, IntegrationKind provider) {
        var place = target.reachable();
        var integration = target.integration();
        long workspaceId = target.item().workspaceId();
        if (integration.kind() != provider || integration.workspaceId() != workspaceId)
            throw new FeedbackNotSentException("Feedback integration does not match the workspace");
        var connection = connections
                .findActive(workspaceId, provider)
                .orElseThrow(() -> new FeedbackNotSentException("SCM connection is unavailable"));
        if (integration.connectionId() != connection.connectionId()
                || (integration.providerAccountId() != null
                        && !integration.providerAccountId().equals(connection.providerAccountId())))
            throw new FeedbackNotSentException("SCM connection changed");
        if (!connection.isAt(place.serverUrl()))
            throw new FeedbackNotSentException("Feedback target belongs to another provider instance");
        return connection;
    }
}
