package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.actions.action.ActionEnded;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.EarlierConnection;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.runtime.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.runtime.SessionReplies;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The direct message between a person and Hephaestus in Slack, as a place where they talk to Hephaestus. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = {"hephaestus.runtime.url", "hephaestus.integration.slack.enabled"})
@RequiredArgsConstructor
public class SlackConversation implements SessionReplies {
    /** Everything that a person says to Hephaestus in Slack belongs to the one standing conversation. */
    private static final String CONVERSATION = "main";

    private final MessageTeams teams;
    private final ConnectionLocks locks;
    private final SlackConversationIdentityResolver identities;
    private final SlackNoticeActions delivery;
    private final PersonalSessionOperations operations;
    private final ToolDisconnects sources;
    private final PrivacyJournal journal;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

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
        // The subject follows the claim of an account, so the receipt reaches Hephaestus that holds the answer now.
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

    /**
     * Brings a message to the personal session of the person.
     *
     * @param withFile the message has a file, which Hephaestus does not read
     * @return false when Hephaestus never takes the message: the person left the workspace, or the connection that they
     *     wrote over was disconnected
     */
    public boolean submit(
            long workspace, long account, Message said, @Nullable String thread, String text, boolean withFile) {
        var at = Objects.requireNonNull(SlackTs.toInstant(said.ts()));
        var input = operations.said(account, CONVERSATION, place(said), said.ts(), at, text);
        var message = input.withObject("message").put("revision", said.ts());
        if (thread != null) message.put("replyTo", thread);
        // The session refuses a false.
        if (withFile) message.put("unreadFile", true);
        try {
            operations.submit(workspace, account, said.key(), at, input);
            return true;
        } catch (ResponseStatusException refused) {
            if (refused.getStatusCode().value() == 403) return false;
            // A repeated delivery can carry the words of a later edit under the key of the message. The event of the
            // edit brings them, so a message that the session holds is not lost.
            if (refused.getStatusCode().value() != 409 || !holds(workspace, account, said.ts())) throw refused;
            return true;
        }
    }

    private boolean holds(long workspace, long account, String ts) {
        return message(workspace, account, ts) != null;
    }

    /** What the session says about an answer that waits. */
    enum Stands {
        YES,
        NO,
        NOT_STORED,
        /** The session gives no answer now. */
        UNKNOWN
    }

    /** @param key the key of the action that brings the answer */
    Stands stands(long workspace, String key, SlackNotice notice) {
        long account = Objects.requireNonNull(notice.personal()).account();
        try {
            var answer = message(workspace, account, SlackNoticeActions.sessionName(key));
            if (answer == null) return Stands.NOT_STORED;
            // A turn that starts again gives its new answer the same name.
            return answer.path("text").asString("").equals(notice.text()) ? Stands.YES : Stands.NO;
        } catch (ResponseStatusException | RestClientException unavailable) {
            return Stands.UNKNOWN;
        }
    }

    private @Nullable JsonNode message(long workspace, long account, String ts) {
        var query = JsonNodeFactory.instance
                .objectNode()
                .put("op", "messages")
                .put("conversation", CONVERSATION)
                .put("message", ts)
                .put("before", 0)
                .put("after", 0);
        var found = operations.inspect(workspace, account, query).required("messages");
        return found.isEmpty() ? null : found.get(0);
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
        // An edit can take all words of a message that has a file. Nothing of it is left to keep.
        boolean deleted = text == null || text.isBlank();
        Long account;
        if (deleted) {
            account =
                    delivery.takeBackMentor(workspace, said.team(), said.channel(), said.ts(), linked, clock.instant());
            if (account == null) {
                // Nobody knows whose message it was, so each Mentor of the workspace hears of it.
                transactions.executeWithoutResult(status -> {
                    var now = record(workspace, said, Change.DELETED);
                    sources.forgetMessage(workspace, said.team(), said.channel(), said.ts(), now);
                });
                return;
            }
        } else {
            // The answer to the earlier words still goes out: the session gives no second answer to an edited message.
            account =
                    linked != null && delivery.mentorAnswers(workspace, said.team(), said.channel(), said.ts(), linked)
                            ? linked
                            : null;
            if (account == null) return;
        }
        String revision = Objects.requireNonNullElse(edit, "deleted");
        var input = operations.input("edited").put("nativeId", said.ts()).put("revision", revision);
        input.set("surface", place(said));
        input.put("text", deleted ? null : text);
        transactions.executeWithoutResult(status -> record(workspace, said, deleted ? Change.DELETED : Change.EDITED));
        operations.submit(workspace, account, said.key() + "/" + revision, at, input);
        // The session can have answered between the first look and the deletion that it holds now.
        if (deleted)
            delivery.takeBackMentor(workspace, said.team(), said.channel(), said.ts(), linked, clock.instant());
    }

    private enum Change {
        EDITED,
        DELETED
    }

    /**
     * The words are outside the database, so the fact is stored before they go. A fact without its change does no
     * harm: the author asked for it.
     */
    private Instant record(long workspace, Message said, Change change) {
        var now = clock.instant();
        journal.record(
                PrivacyJournalKind.SLACK_MESSAGE_CHANGED,
                Map.of(
                        "workspaceId",
                        workspace,
                        "slackTeamId",
                        new NativeId(said.team()),
                        "channelId",
                        new NativeId(said.channel()),
                        "message",
                        new NativeId(said.ts()),
                        "through",
                        now,
                        "change",
                        change));
        return now;
    }

    /**
     * Whether the answer may still go out: to the same connection, the same person and their direct message. While Slack
     * refuses the token, the answer waits, so the refusal does not end it here.
     */
    public boolean current(long workspace, SlackNotice notice) {
        var scope = notice.personal();
        if (scope == null) return true;
        var use = teams.findUse(workspace);
        var team = (use.tokenRefused() ? teams.findActive(workspace) : use.allowed())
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
        String name = SlackNoticeActions.answerName(account, reply.message());
        if (name == null) throw new IllegalArgumentException("invalid");
        String user = identities.resolveSlackUserId(account, team).orElseThrow(SecurityException::new);
        var notice = new SlackNotice(
                reply.channel(),
                reply.thread(),
                reply.answers(),
                reply.text(),
                false,
                null,
                new SlackNotice.ConversationSource(team, user, account, reply.key()));
        if (!current(workspace, notice)) throw new SecurityException();
        var answer = JsonNodeFactory.instance.objectNode();
        return delivery.answer(workspace, new SlackNoticeActions.Answer(team, user, account, name), notice)
                ? answer.put("state", "pending").put("reason", "Waiting for Slack")
                : answer.put("state", "refused").put("reason", "The message was deleted");
    }

    @Override
    public void removed(long workspace, long account, String message) {
        String name = SlackNoticeActions.answerName(account, message);
        if (name == null) return;
        delivery.takeBackAnswer(workspace, account, name, clock.instant());
    }
}
