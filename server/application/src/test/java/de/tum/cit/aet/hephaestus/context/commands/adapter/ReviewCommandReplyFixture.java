package de.tum.cit.aet.hephaestus.context.commands.adapter;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRequest;
import de.tum.cit.aet.hephaestus.context.commands.action.AgentActions;
import de.tum.cit.aet.hephaestus.context.commands.contract.Message;
import de.tum.cit.aet.hephaestus.context.commands.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import java.time.Clock;
import java.util.List;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

/** The production adapter of answers to review commands over a sink of the test, for a test of another package. */
public final class ReviewCommandReplyFixture {
    private ReviewCommandReplyFixture() {}

    public static ActionAdapter adapter(ScmCommentReplySink sink) {
        return adapter(mock(AgentActions.class), sink);
    }

    /** What the adapter queues for one command on GitHub. */
    public static ActionRequest request(ScmCommentReplySink sink) {
        var actions = mock(AgentActions.class);
        adapter(actions, sink).want(message("45", 2L, 3L, "repo#4", "Answer"));
        var request = ArgumentCaptor.forClass(ActionRequest.class);
        verify(actions).enqueue(request.capture());
        return request.getValue();
    }

    static Message message(String comment, long workspaceId, long itemId, String address, String text) {
        return new Message(
                "review-command:" + workspaceId + ":GITHUB:" + comment,
                workspaceId,
                new Message.Place(IntegrationKind.GITHUB.name(), 8L, itemId, address, comment),
                text);
    }

    private static ReviewCommandReplyAdapter adapter(AgentActions actions, ScmCommentReplySink sink) {
        return new ReviewCommandReplyAdapter(
                actions,
                List.of(sink),
                mock(ActiveConnections.class),
                mock(ConnectionLocks.class),
                mock(MessageOwner.class),
                ScmFeedbackFixtures.formatter(),
                JsonMapper.shared(),
                Clock.systemUTC());
    }
}
