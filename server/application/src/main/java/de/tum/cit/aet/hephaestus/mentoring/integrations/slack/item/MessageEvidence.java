package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item;

import static de.tum.cit.aet.hephaestus.work.spi.EvidencePiece.UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.work.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention.SlackHistory;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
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
        return readers.flatMap(check -> check.check(request.item().workspaceId(), request.reader(), id))
                .map(proof -> () -> read(request, id, citation, at, proof));
    }

    private EvidencePiece read(Request request, long id, Citation citation, int at, ChannelReaders.Proof proof) {
        long ws = request.item().workspaceId();
        Long connection = request.item().connectionId();
        if (connection == null
                || !IntegrationKind.SLACK.name().equals(request.item().sourceTool())) return UNAVAILABLE;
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
                || !projection.permitsReader(ws, request.reader(), team.teamId())) return UNAVAILABLE;
        String channel = thread.getSlackChannelId();
        String ts = thread.getSlackThreadTs();
        if (!proof.permits(request.reader(), team, channel)
                || !messages.fitsEvidenceWindow(ws, team.teamId(), channel, ts)
                || !(references
                                .whole(ws, List.of(request.item()))
                                .get(request.item().itemId())
                        instanceof ProviderReference.Visible source)
                || projection.threadReadability(ws, team.teamId(), channel, ts)
                        != ThreadProjection.ThreadReadability.READABLE) return UNAVAILABLE;
        var payload = projection.threadPayload(ws, team.teamId(), channel, ts);
        if (!ThreadEvents.version(json.writeValueAsBytes(payload), thread.getLastTs())
                .value()
                .equals(request.version())) return UNAVAILABLE;
        var now = clock.instant();
        var oldest = now.minus(SlackHistory.VISIBLE_HISTORY);
        var all = payload.path("messages");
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
            if (!sent.isAfter(oldest)) {
                if (i == at && citation.matches(text))
                    return new EvidencePiece.Message(
                            "MESSAGE",
                            source,
                            request.version(),
                            request.observedAt(),
                            List.of("This message is too old to show here."),
                            List.of(),
                            -1);
                continue;
            }
            if (!author.matches("[A-Z0-9]{1,64}")
                    || text.isBlank()
                    || text.length() > 4096
                    || plain(text).length() > 4096) continue;
            if (i == at) {
                if (!citation.matches(text)) return citation.quoteOnly();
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
