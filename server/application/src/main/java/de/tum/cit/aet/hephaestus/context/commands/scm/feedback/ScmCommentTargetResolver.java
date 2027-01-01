package de.tum.cit.aet.hephaestus.context.commands.scm.feedback;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Gives the place of a message only while the workspace has the connection that the message was made for. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmCommentTargetResolver {
    private final ActiveConnections connections;

    public String serverUrl(CommentTarget target, IntegrationKind provider) {
        return connection(target, provider).serverUrl();
    }

    public String subject(CommentTarget target, IntegrationKind provider) {
        connection(target, provider);
        return target.reachable().subject();
    }

    /** The provider's own ID of the work at {@link #subject}, so that a writer can prove the number still names it. */
    public long nativeId(CommentTarget target, IntegrationKind provider) {
        connection(target, provider);
        return target.reachable().nativeId();
    }

    private ActiveConnection connection(CommentTarget target, IntegrationKind provider) {
        var place = target.reachable();
        var integration = target.integration();
        long workspaceId = target.item().workspaceId();
        if (!integration.kind().equals(provider) || integration.workspaceId() != workspaceId)
            throw new FeedbackNotSentException("Feedback integration does not match the workspace");
        var connection = connections
                .findActive(workspaceId, integration.connectionId())
                .orElseThrow(() -> new FeedbackNotSentException("SCM connection is unavailable"));
        if (integration.connectionId() != connection.connectionId()
                || !provider.equals(connection.kind())
                || (integration.providerAccountId() != null
                        && !integration.providerAccountId().equals(connection.providerAccountId())))
            throw new FeedbackNotSentException("SCM connection changed");
        if (!connection.isAt(place.serverUrl()))
            throw new FeedbackNotSentException("Feedback target belongs to another provider instance");
        return connection;
    }
}
