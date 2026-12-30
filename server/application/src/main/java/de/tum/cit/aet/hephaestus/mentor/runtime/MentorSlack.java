package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackNotice;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackNoticeActions;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.EarlierConnection;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = {"hephaestus.runtime.url", "hephaestus.integration.slack.enabled"})
@RequiredArgsConstructor
public class MentorSlack {
    private final MessageTeams teams;
    private final ConnectionLocks locks;
    private final SlackConversationIdentityResolver identities;
    private final SlackNoticeActions delivery;
    private final SlackMessageRepository messages;
    private final SlackChannelConsentGate consent;
    private final MentorOperations operations;
    private final ObjectMapper json;

    public void mention(String team, String channel, String user, String ts, String thread, String text) {
        if (!text.contains("<@")) return;
        var workspace = consent.ingestWorkspaceId(team, channel);
        if (workspace.isEmpty()) return;
        long ws = workspace.get();
        var current = teams.findUse(ws).allowed();
        if (current.isEmpty()
                || current.get().botUserId() == null
                || !text.contains("<@" + current.get().botUserId() + ">")) return;
        identities.resolveActiveAccountId(ws, team, user).ifPresent(account -> {
            String root = thread.isBlank() ? ts : thread;
            if (discussion(ws, team, channel, root, ts, user, account) == null) return;
            submit(
                    ws,
                    account,
                    team,
                    channel,
                    ts,
                    root,
                    true,
                    "Read the current thread and answer the mention if useful.");
        });
    }

    public void submit(
            long workspace,
            long account,
            String team,
            String channel,
            String ts,
            @Nullable String thread,
            boolean shared,
            String text) {
        var at = Objects.requireNonNull(SlackTs.toInstant(ts)).toString();
        String id = "slack:" + team + ":" + channel + ":" + ts;
        var cause = json.createObjectNode().put("source", "slack").put("id", id).put("at", at);
        var event = json.createObjectNode().put("kind", "message");
        var message = event.putObject("message")
                .put("sender", Long.toString(account))
                .put("at", at)
                .put("nativeId", ts)
                .put("revision", ts)
                .put("text", text);
        message.putArray("attachments");
        var route = message.putObject("conversation")
                .put("kind", shared ? "shared" : "dm")
                .put("connection", team)
                .put("channel", channel)
                .put("id", room(team, channel, thread, shared));
        if (shared) route.put("thread", thread);
        if (thread != null) message.put("replyTo", thread);
        operations.submit(workspace, account, cause, event);
    }

    private static String room(String team, String channel, @Nullable String thread, boolean shared) {
        return (shared ? "shared:" : "dm:") + team + ":" + channel + (thread == null ? "" : ":" + thread);
    }

    private @Nullable JsonNode discussion(
            long workspace, String team, String channel, String thread, String ts, String user, long account) {
        if (!consent.ingestAllowed(workspace, team, channel)) return null;
        var rows = messages.findThreadMessages(workspace, team, channel, thread, PageRequest.of(0, 101));
        if (rows.size() > 100 || rows.isEmpty() || !rows.getFirst().slackTs().equals(thread)) return null;
        var result = json.createObjectNode();
        var visible = result.putArray("messages");
        boolean found = false;
        for (var row : rows) {
            if (row.text() == null || !team.equals(row.slackTeamId())) return null;
            if (row.slackTs().equals(ts)
                    && Objects.equals(row.authorAccountId(), account)
                    && user.equals(row.authorSlackUserId())) found = true;
            visible.addObject().put("id", row.slackTs()).put("text", row.text());
        }
        if (!found) return null;
        result.put("digest", CanonicalDigest.sha256Hex(visible.toString()));
        return result;
    }

    public boolean current(long workspace, SlackNotice notice) {
        var scope = notice.mentor();
        if (scope == null) return true;
        var team = teams.findUse(workspace)
                .allowed()
                .filter(t -> t.teamId().equals(scope.team()))
                .orElse(null);
        if (team == null
                || !locks.share(workspace, team.connection())
                || team.since() != null && EarlierConnection.owns(notice.messageTs(), team.since())
                || identities
                        .resolveActiveAccountId(workspace, scope.team(), scope.user())
                        .filter(id -> id == scope.account())
                        .isEmpty()) return false;
        if (scope.digest() == null) return notice.channelId().startsWith("D");
        if (notice.threadTs() == null) return false;
        var thread = discussion(
                workspace,
                scope.team(),
                notice.channelId(),
                notice.threadTs(),
                notice.messageTs(),
                scope.user(),
                scope.account());
        return thread != null && scope.digest().equals(thread.required("digest").asString());
    }

    JsonNode handle(Binding b, JsonNode action, boolean write) {
        var route = action.required("destination");
        var cause = action.required("cause");
        boolean shared = "shared".equals(route.required("kind").asString());
        String team = route.required("connection").asString(),
                channel = route.required("channel").asString();
        String prefix = "slack:" + team + ":" + channel + ":";
        String key = cause.required("id").asString();
        if (!"slack".equals(cause.required("source").asString())
                || !key.startsWith(prefix)
                || action.has("result")
                || action.has("workComment")) throw new SecurityException();
        String ts = key.substring(prefix.length());
        String thread = shared
                ? route.required("thread").asString()
                : action.path("replyTo").asString(null);
        if (!room(team, channel, thread, shared).equals(route.required("id").asString())
                || SlackTs.toInstant(ts) == null
                || thread != null && SlackTs.toInstant(thread) == null) throw new SecurityException();
        String user = identities.resolveSlackUserId(b.account(), team).orElseThrow(SecurityException::new);
        if (!write) {
            if (!shared
                    || teams.findUse(b.workspace())
                            .allowed()
                            .filter(t -> t.teamId().equals(team))
                            .isEmpty()) throw new SecurityException();
            var snapshot =
                    discussion(b.workspace(), team, channel, Objects.requireNonNull(thread), ts, user, b.account());
            if (snapshot == null) throw new SecurityException();
            return snapshot;
        }
        var scope = new SlackNotice.MentorSource(
                team,
                user,
                b.account(),
                shared ? action.required("threadDigest").asString() : null);
        var notice =
                new SlackNotice(channel, thread, ts, action.required("text").asString(), false, null, scope);
        if (!current(b.workspace(), notice)) throw new SecurityException();
        delivery.reply(b.workspace(), team, user, b.account(), notice);
        return json.createObjectNode().put("state", "pending").put("reason", "Waiting for Slack");
    }
}
