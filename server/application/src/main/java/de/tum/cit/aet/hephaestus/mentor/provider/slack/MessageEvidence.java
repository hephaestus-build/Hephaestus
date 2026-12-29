package de.tum.cit.aet.hephaestus.mentor.provider.slack;

import static de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO.UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.work.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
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
public class MessageEvidence implements EvidenceReader {
    private static final Pattern PATH =
            Pattern.compile("context/conversation_thread[.]json#/messages/(0|[1-9][0-9]?)/text");
    private final MessageTeams connections;
    private final SlackThreadRepository threads;
    private final SlackMessageRepository messages;
    private final SlackThreadProjector projection;
    private final ObjectMapper json;

    @Override
    public boolean supports(ItemKind kind) {
        return ThreadEvents.THREAD.equals(kind);
    }

    @Override
    public EvidencePieceDTO read(Request request) {
        var citation = request.citation();
        var id = request.item().sourceId();
        if (id == null || citation == null || !ThreadItemDescriptor.RECORD_SOURCE.equals(citation.source()))
            return UNAVAILABLE;
        long ws = request.item().workspaceId();
        var team = connections.findUse(ws).allowed().orElse(null);
        var thread = threads.findConsentedCandidateRow(ws, id).orElse(null);
        if (team == null
                || team.workspaceId() != ws
                || team.teamId().isBlank()
                || thread == null
                || thread.getWorkspaceId() != ws
                || !team.teamId().equals(thread.getSlackTeamId())
                || Arrays.stream(thread.getParticipantAccountIds()).noneMatch(a -> a == request.reader())
                || !projection.permitsReader(ws, request.reader(), team.teamId())) return UNAVAILABLE;
        String channel = thread.getSlackChannelId();
        String ts = thread.getSlackThreadTs();
        if (!messages.fitsEvidenceWindow(ws, team.teamId(), channel, ts)
                || projection.threadReadability(ws, channel, ts) != ThreadProjection.ThreadReadability.READABLE)
            return UNAVAILABLE;
        var payload = projection.threadPayload(ws, channel, ts);
        if (!ThreadEvents.version(json.writeValueAsBytes(payload), thread.getLastTs())
                .value()
                .equals(request.version())) return UNAVAILABLE;
        var match = PATH.matcher(citation.path());
        if (!match.matches()) return citation.quoteOnly();
        int at = Integer.parseInt(match.group(1));
        var all = payload.path("messages");
        var origin = ProviderReference.Origin.connection(
                team.ref().connectionId(), team.ref().kind(), null);
        var name = thread.getSlackChannelName();
        var place = ref(origin, channel, "channel", name == null || name.length() > 128 ? null : plain(name), null);
        var source = ref(origin, id.toString(), ThreadEvents.THREAD.value(), null, place.asPlace());
        var turns = new ArrayList<EvidencePieceDTO.Turn>();
        int selected = -1;
        for (int i = Math.max(0, at - 2); i < Math.min(all.size(), at + 3); i++) {
            var row = all.path(i);
            String author = row.path("author").asString("");
            String stamp = row.path("ts").asString("");
            String text = row.path("text").asString("");
            var sent = projection.sourceEffectiveAt(stamp);
            if (sent == null
                    || !author.matches("[A-Z0-9]{1,64}")
                    || text.isBlank()
                    || text.length() > 4096
                    || plain(text).length() > 4096) continue;
            if (i == at) {
                if (!citation.matches(text)) return citation.quoteOnly();
                selected = turns.size();
            }
            String label = row.path("authorName").asString("");
            var person =
                    origin.person(author, null, label.isBlank() || label.length() > 128 ? null : plain(label), null);
            turns.add(new EvidencePieceDTO.Turn(
                    ref(origin, channel + "/" + stamp, "message", null, place.asPlace()), person, plain(text), sent));
        }
        if (selected < 0) return UNAVAILABLE;
        return new EvidencePieceDTO.Message(
                "MESSAGE",
                source,
                request.version(),
                request.observedAt(),
                List.of("Only nearby messages that are available appear here. Reactions aren’t included."),
                turns,
                selected);
    }

    private static ProviderReference.Visible ref(
            ProviderReference.Origin origin,
            String id,
            String kind,
            @Nullable String name,
            ProviderReference.@Nullable Place place) {
        String noun = kind.equals(ThreadEvents.THREAD.value()) ? "thread" : kind;
        return new ProviderReference.Visible(
                "AVAILABLE",
                id,
                kind,
                origin,
                new ProviderReference.Noun(noun, noun + "s"),
                null,
                name,
                null,
                null,
                null,
                null,
                null,
                place);
    }
}
