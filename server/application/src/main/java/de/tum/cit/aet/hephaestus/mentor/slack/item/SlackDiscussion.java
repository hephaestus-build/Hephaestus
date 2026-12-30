package de.tum.cit.aet.hephaestus.mentor.slack.item;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackDiscussion implements ThreadDiscussion {
    private final ChannelReaders readers;
    private final MessageTeams teams;
    private final SlackThreadRepository threads;
    private final SlackMessageRepository messages;
    private final ThreadItemSource source;
    private final SlackThreadProjector projector;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionOperations transactions;

    private record Grant(MessageTeam team, SlackThreadRepository.SettledCandidateRow thread, String dependency) {}

    private <T> Optional<T> admitted(
            SourceOperations.Access access, ItemRef item, String revision, Function<Grant, Optional<T>> read) {
        long reader = access.accountId();
        Long id = item.sourceId();
        Long connection = item.connectionId();
        long ws = item.workspaceId();
        if (reader <= 0
                || !access.audience().equals("PERSONAL")
                || access.workspaceId() != ws
                || connection == null
                || id == null
                || revision.isBlank()
                || !source.supports(item)) return Optional.empty();
        // A live check declines inside a transaction. No local roster or DM can replace it.
        var live = readers.check(ws, reader, id).orElse(null);
        if (live == null) return Optional.empty();
        var purpose = switch (access.ownerKind()) {
            case "mentor" -> SourceUsePurpose.CONVERSATIONAL_MENTORING;
            case "calibration" -> SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
            default -> SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        };
        return Optional.ofNullable(transactions.execute(status -> {
            var team = teams.findUse(ws, connection).allowed().orElse(null);
            var thread = threads.findConsentedCandidateRow(ws, id).orElse(null);
            if (team == null
                    || thread == null
                    || !connection.equals(thread.getConnectionId())
                    || !team.teamId().equals(thread.getSlackTeamId())
                    || !live.permits(reader, team, thread.getSlackChannelId())) return null;
            var epoch = thread.getConsentId();
            var floor = thread.getIngestAfter();
            if (epoch == null
                    || floor == null
                    || !source.permits(item, purpose)
                    || !messages.fitsEvidenceWindow(
                            ws, team.teamId(), thread.getSlackChannelId(), thread.getSlackThreadTs())
                    || !threads.references(ws, connection, reader, team.teamId(), List.of(id))
                            .contains(id)) return null;
            var token = team.connection();
            String key = new CanonicalDigest()
                    .add("slack.discussion")
                    .add(Long.toString(ws))
                    .add(connection.toString())
                    .add(Long.toString(token.lifecycleGeneration()))
                    .add(Long.toString(token.credentialGeneration()))
                    .add(team.teamId())
                    .add(thread.getSlackChannelId())
                    .add(epoch.toString())
                    .add(floor.toString())
                    .add(id.toString())
                    .add(thread.getSlackThreadTs())
                    .add(revision)
                    .add(Long.toString(reader))
                    .hex();
            var result = read.apply(new Grant(team, thread, key));
            return live.permits(reader, team, thread.getSlackChannelId()) ? result.orElse(null) : null;
        }));
    }

    @Override
    public Optional<SourceOperationManifest.Proof> authorize(
            SourceOperations.Access access, ItemRef item, String revision) {
        var expires = clock.instant().plusSeconds(60);
        return admitted(
                        access,
                        item,
                        revision,
                        grant -> Optional.of(new SourceOperationManifest.Proof(
                                expires,
                                List.of(grant.dependency()),
                                Stream.concat(
                                                Stream.of(access.accountId()),
                                                Arrays.stream(grant.thread().getParticipantAccountIds())
                                                        .boxed())
                                        .distinct()
                                        .sorted()
                                        .toList())))
                .filter(proof -> clock.instant().isBefore(expires));
    }

    @Override
    public Optional<Discussion> open(SourceOperations.Access access, ItemSnapshot pinned) {
        return admitted(access, pinned.item(), pinned.version().value(), grant -> discussion(pinned, grant));
    }

    private Optional<Discussion> discussion(ItemSnapshot pinned, Grant grant) {
        var item = pinned.item();
        if (!grant.team().ref().equals(pinned.integration())) return Optional.empty();
        var thread = grant.thread();
        String root = thread.getSlackThreadTs();
        var payload =
                projector.threadPayload(item.workspaceId(), grant.team().teamId(), thread.getSlackChannelId(), root);
        if (!ThreadEvents.version(json.writeValueAsBytes(payload), thread.getLastTs())
                .equals(pinned.version())) return Optional.empty();
        var admitted = new ArrayList<Message>();
        boolean partial = payload.path("truncated").asBoolean(true);
        for (var turn : payload.path("messages")) {
            String ts = turn.path("ts").asString("");
            var sentAt = SlackTs.toInstant(ts);
            String author = turn.path("author").asString("");
            String text = turn.path("text").asString("");
            if (sentAt == null
                    || !SlackTs.ofInstant(sentAt).equals(ts)
                    || ts.compareTo(root) < 0
                    || sentAt.isAfter(clock.instant())
                    || author.isBlank()
                    || text.isBlank()) {
                partial = true;
                continue;
            }
            admitted.add(new Message(
                    ts, sentAt, !root.equals(ts), turn.path("edited").asBoolean(false), author, text));
        }
        if (admitted.isEmpty()) return Optional.empty();
        return Optional.of(
                new Discussion(root, admitted, partial || admitted.getFirst().reply()));
    }

    @Override
    public List<SourceOperations.Section> read(SourceOperations.Access access, ItemSnapshot pinned) {
        var discussion = open(access, pinned).orElse(null);
        if (discussion == null) return List.of();
        String revision = pinned.version().value();
        var entries = discussion.messages().stream()
                .map(message -> {
                    String occurrence = new CanonicalDigest()
                            .add("slack.message")
                            .add(Long.toString(pinned.item().workspaceId()))
                            .add(Long.toString(pinned.item().itemId()))
                            .add(message.ts())
                            .hex();
                    return new SourceOperations.Entry(
                            occurrence,
                            revision,
                            "item/messages/" + message.ts() + ".txt",
                            message.text(),
                            message.author(),
                            null,
                            null,
                            List.of(),
                            ThreadItemDescriptor.RECORD_SOURCE,
                            null);
                })
                .toList();
        return List.of(new SourceOperations.Section(
                "discussion",
                discussion.partial() ? "partial" : "complete",
                entries,
                discussion.partial() ? List.of(ThreadItemDescriptor.THREAD_NOT_STORED_WHOLE) : List.of()));
    }
}
