package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece.UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class MessageEvidence implements EvidenceReader.Checked {
    private static final Pattern PATH =
            Pattern.compile("context/conversation_thread[.]json#/messages/(0|[1-9][0-9]?)/text");
    private final MessageTeams connections;
    private final SlackThreadRepository threads;
    private final SlackMessageRepository messages;
    private final SlackThreadProjector projection;
    private final ObjectMapper json;
    private final ThreadReferences references;
    private final Optional<ChannelReaders> readers;
    private final Clock clock;
    private final ShownAuthors authors;
    private final TransactionOperations transactions;

    @Override
    public boolean supports(ItemKind kind) {
        return ThreadEvents.THREAD.equals(kind);
    }

    @Override
    public Optional<Supplier<EvidencePiece>> authorize(Request request) {
        var citation = request.citation();
        var id = threads.threadId(request.item());
        if (id == null || citation == null || !ThreadItemDescriptor.RECORD_SOURCE.equals(citation.source()))
            return Optional.empty();
        var match = PATH.matcher(citation.path());
        if (!match.matches()) return Optional.empty();
        int at = Integer.parseInt(match.group(1));
        var check = readers.orElse(null);
        if (check == null) return Optional.empty();
        long workspace = request.item().workspaceId();
        var proof = check.check(workspace, request.reader(), id).orElse(null);
        if (proof == null) return Optional.empty();
        var thread = threads.findConsentedCandidateRow(workspace, id).orElse(null);
        if (thread == null) return Optional.empty();
        if (recent(thread.getSlackThreadTs())) return Optional.of(() -> read(request, id, citation, at, proof, null));
        var window = transactions.execute(status -> window(request, id, proof));
        if (window == null) return Optional.empty();
        var turns = new ArrayList<ThreadDiscussion.Message>();
        for (int i = Math.max(0, at - 2); i < Math.min(window.messages().size(), at + 3); i++) {
            var row = window.messages().path(i);
            String stamp = row.path("ts").asString("");
            var time = projection.sourceEffectiveAt(stamp);
            if (time == null || time.isAfter(clock.instant())) continue;
            turns.add(new ThreadDiscussion.Message(
                    stamp,
                    time,
                    !stamp.equals(window.root()),
                    row.path("edited").asBoolean(false),
                    row.path("author").asString(""),
                    row.path("text").asString(""),
                    null,
                    null,
                    null));
        }
        var confirmed = check.confirm(
                window.team(), window.channel(), new ThreadDiscussion.Discussion(window.root(), turns, true));
        var live = new Confirmation(window.team(), window.channel(), window.root(), Set.copyOf(confirmed.keySet()));
        return Optional.of(() -> read(request, id, citation, at, proof, live));
    }

    private boolean recent(String root) {
        var sent = projection.sourceEffectiveAt(root);
        return sent != null && sent.isAfter(clock.instant().minus(SlackHistory.VISIBLE_HISTORY));
    }

    private record Confirmation(MessageTeam team, String channel, String root, Set<String> stamps) {}

    private record Window(
            MessageTeam team, String channel, String root, ProviderReference.Visible source, JsonNode messages) {}

    private @Nullable Window window(Request request, long id, ChannelReaders.Proof proof) {
        long ws = request.item().workspaceId();
        Long connection = request.item().connectionId();
        if (connection == null
                || !IntegrationKind.SLACK.name().equals(request.item().sourceTool())) return null;
        var team = connections.findUse(ws, connection).allowed().orElse(null);
        var thread = threads.findConsentedCandidateRow(ws, id).orElse(null);
        if (team == null
                || team.workspaceId() != ws
                || team.teamId().isBlank()
                || thread == null
                || thread.getWorkspaceId() != ws
                || !connection.equals(thread.getConnectionId())
                || team.connection().connectionId() != connection
                || !team.teamId().equals(thread.getSlackTeamId())
                || !projection.permitsReader(ws, request.reader(), team.teamId())) return null;
        String channel = thread.getSlackChannelId();
        String ts = thread.getSlackThreadTs();
        if (!proof.permits(request.reader(), team, channel)
                || !messages.fitsEvidenceWindow(ws, team.teamId(), channel, ts)
                || !(references
                                .whole(ws, List.of(request.item()))
                                .get(request.item().itemId())
                        instanceof ProviderReference.Visible source)
                || projection.threadReadability(ws, team.teamId(), channel, ts)
                        != ThreadProjection.ThreadReadability.READABLE) return null;
        var payload = projection.threadPayload(ws, team.teamId(), channel, ts);
        if (!ThreadEvents.version(json.writeValueAsBytes(payload), thread.getLastTs())
                .value()
                .equals(request.version())) return null;
        return new Window(team, channel, ts, source, payload.path("messages"));
    }

    private EvidencePiece read(
            Request request,
            long id,
            Citation citation,
            int at,
            ChannelReaders.Proof proof,
            @Nullable Confirmation live) {
        // The authorized snapshot must still name the same connection, channel, thread and exact projection version.
        var window = window(request, id, proof);
        if (window == null) return UNAVAILABLE;
        if (live == null
                ? !recent(window.root())
                : !live.team().equals(window.team())
                        || !live.channel().equals(window.channel())
                        || !live.root().equals(window.root())) return UNAVAILABLE;
        var source = window.source();
        var team = window.team();
        String channel = window.channel();
        String ts = window.root();
        long ws = request.item().workspaceId();
        var now = clock.instant();
        var oldest = now.minus(SlackHistory.VISIBLE_HISTORY);
        var all = window.messages();
        var origin = source.origin();
        var names = authors.names(ws, team.teamId(), all);
        var turns = new ArrayList<EvidencePiece.Turn>();
        int selected = -1;
        for (int i = Math.max(0, at - 2); i < Math.min(all.size(), at + 3); i++) {
            var row = all.path(i);
            String author = row.path("author").asString("");
            String stamp = row.path("ts").asString("");
            String text = row.path("text").asString("");
            var sent = projection.sourceEffectiveAt(stamp);
            if (sent == null || sent.isAfter(now)) continue;
            if (live == null ? !sent.isAfter(oldest) : !live.stamps().contains(stamp)) {
                if (i == at && citation.matches(text))
                    return new EvidencePiece.Message(
                            "MESSAGE",
                            source,
                            request.version(),
                            request.observedAt(),
                            List.of("Slack couldn’t confirm this message."),
                            List.of(),
                            -1);
                continue;
            }
            if (!author.matches("[A-Z0-9]{1,64}")
                    || text.isBlank()
                    || text.length() > 4096
                    || plain(text).length() > 4096) continue;
            if (i == at) {
                if (!citation.matches(text)) return live == null ? citation.quoteOnly() : UNAVAILABLE;
                selected = turns.size();
            }
            String label = names.getOrDefault(author, "");
            var person =
                    origin.person(author, null, label.isBlank() || label.length() > 128 ? null : plain(label), null);
            turns.add(new EvidencePiece.Turn(
                    message(source, stamp, SlackLinks.message(team, channel, ts, stamp)),
                    person,
                    plain(text),
                    sent,
                    row.path("edited").asBoolean(false)));
        }
        if (selected < 0) return UNAVAILABLE;
        return new EvidencePiece.Message(
                "MESSAGE",
                source,
                request.version(),
                request.observedAt(),
                List.of("Only nearby messages that are available appear here. Reactions aren’t included."),
                turns,
                selected);
    }

    private static ProviderReference.Visible message(
            ProviderReference.Visible source, String stamp, @Nullable String url) {
        return new ProviderReference.Visible(
                "AVAILABLE",
                source.id() + "/" + stamp,
                "message",
                source.origin(),
                new ProviderReference.Noun("message", "messages"),
                null,
                null,
                null,
                url,
                null,
                null,
                null,
                source.asPlace());
    }
}
