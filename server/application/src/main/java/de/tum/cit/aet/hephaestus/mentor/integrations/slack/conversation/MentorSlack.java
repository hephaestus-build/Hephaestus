package de.tum.cit.aet.hephaestus.mentor.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.actions.action.ActionEnded;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.EarlierConnection;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorOperations;
import de.tum.cit.aet.hephaestus.mentor.runtime.SessionReplies;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The direct message between a person and Hephaestus in Slack, as a place where they talk to their Mentor. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = {"hephaestus.runtime.url", "hephaestus.integration.slack.enabled"})
@RequiredArgsConstructor
public class MentorSlack implements SessionReplies {
    /** Everything that a person says to their Mentor in Slack belongs to the one standing conversation. */
    private static final String CONVERSATION = "main";

    private final MessageTeams teams;
    private final ConnectionLocks locks;
    private final SlackConversationIdentityResolver identities;
    private final SlackNoticeActions delivery;
    private final MentorOperations operations;
    private final ApplicationEventPublisher events;

    public record Settlement(
            long workspace,
            UUID action,
            @ContentFree String key,
            @ContentFree String state) {}

    /** The action ended in its transaction. The session hears of it after the commit, until it has confirmed. */
    public void ended(ActionEnded ended, String key, boolean found) {
        String state = switch (ended.state()) {
            case DONE -> found ? "confirmed" : "uncertain";
            case UNCERTAIN -> "uncertain";
            default -> "failed";
        };
        events.publishEvent(new Settlement(Objects.requireNonNull(ended.workspaceId()), ended.id(), key, state));
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void settled(Settlement item) {
        // The subject follows the claim of an account, so the receipt reaches the Mentor that holds the answer now.
        var account = delivery.mentorSubject(item.workspace(), item.action());
        if (account == null) return;
        try {
            operations.receipt(item.workspace(), account, item.action() + "/" + item.state(), item.key(), item.state());
        } catch (ResponseStatusException failure) {
            // The session is erased.
            if (failure.getStatusCode().value() != 403) throw failure;
        }
    }

    /** One message in the direct message, as Slack names it. */
    public record Message(String team, String channel, String ts) {
        private String key() {
            return "slack:" + team + ":" + channel + ":" + ts;
        }
    }

    private ObjectNode place(Message said) {
        return operations.input("tool").put("connection", said.team()).put("channel", said.channel());
    }

    public void submit(long workspace, long account, Message said, @Nullable String thread, String text) {
        var at = Objects.requireNonNull(SlackTs.toInstant(said.ts()));
        var input = operations.said(account, CONVERSATION, place(said), said.ts(), at, text);
        var message = input.withObject("message").put("revision", said.ts());
        if (thread != null) message.put("replyTo", thread);
        operations.submit(workspace, account, said.key(), at, input);
    }

    /** The person edited or deleted a message in the direct message. {@code text} is null for a deletion. */
    public void revise(long workspace, Message said, String user, @Nullable String edit, @Nullable String text) {
        var original = SlackTs.toInstant(said.ts());
        if (original == null || !said.channel().startsWith("D")) return;
        var at = edit == null ? original : SlackTs.toInstant(edit);
        if (at == null) return;
        var linked = user.isBlank()
                ? null
                : identities
                        .resolveActiveAccountId(workspace, said.team(), user)
                        .orElse(null);
        if (linked == null && text != null) return;
        var account = delivery.withdrawMentor(workspace, said.team(), said.channel(), said.ts(), linked);
        if (account == null) return;
        String revision = Objects.requireNonNullElse(edit, "deleted");
        var input = operations.input("edited").put("nativeId", said.ts()).put("revision", revision);
        input.set("surface", place(said));
        input.put("text", text == null || text.isBlank() ? null : text);
        operations.submit(workspace, account, said.key() + "/" + revision, at, input);
    }

    /** Whether the answer may still go out: to the same connection, the same person and their direct message. */
    public boolean current(long workspace, SlackNotice notice) {
        var scope = notice.mentor();
        if (scope == null) return true;
        var team = teams.findUse(workspace)
                .allowed()
                .filter(t -> t.teamId().equals(scope.team()))
                .orElse(null);
        return team != null
                && locks.share(workspace, team.connection())
                && (team.since() == null || !EarlierConnection.owns(notice.messageTs(), team.since()))
                && notice.channelId().startsWith("D")
                && identities
                        .resolveActiveAccountId(workspace, scope.team(), scope.user())
                        .filter(id -> id == scope.account())
                        .isPresent();
    }

    @Override
    public JsonNode reply(long workspace, long account, Reply reply) {
        String team = reply.connection();
        if (SlackTs.toInstant(reply.answers()) == null
                || (reply.thread() != null && SlackTs.toInstant(reply.thread()) == null)) throw new SecurityException();
        String user = identities.resolveSlackUserId(account, team).orElseThrow(SecurityException::new);
        var notice = new SlackNotice(
                reply.channel(),
                reply.thread(),
                reply.answers(),
                reply.text(),
                false,
                null,
                new SlackNotice.MentorSource(team, user, account, reply.key()));
        if (!current(workspace, notice)) throw new SecurityException();
        delivery.reply(workspace, team, user, account, notice);
        return JsonNodeFactory.instance.objectNode().put("state", "pending").put("reason", "Waiting for Slack");
    }
}
