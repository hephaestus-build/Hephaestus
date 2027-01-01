package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadProjection.ThreadReadability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReadRule;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemWriterSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class ThreadItemSource implements ItemWriterSource, ItemSourceAccess {
    private static final ItemReadRule READS = new ItemReadRule(Map.of(ThreadEvents.THREAD, ItemReadRule.Kind.THREAD));

    private final SlackThreadRepository threads;
    private final SlackMessageRepository messages;
    private final SlackThreadProjector projection;
    private final GitProviderRegistry providers;
    private final ObjectMapper mapper;
    private final MessageTeams connections;

    public ThreadItemSource(
            SlackThreadRepository threads,
            SlackMessageRepository messages,
            SlackThreadProjector projection,
            GitProviderRegistry providers,
            ObjectMapper mapper,
            MessageTeams connections) {
        this.threads = threads;
        this.messages = messages;
        this.projection = projection;
        this.providers = providers;
        this.mapper = mapper;
        this.connections = connections;
    }

    @Override
    public Set<ItemKind> kinds() {
        return READS.kinds();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        return permitted(item, SourceReadAudience.PROCESSING);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permits(ItemRef item, SourceUsePurpose purpose, SourceReadAudience audience) {
        return permitted(item, Objects.requireNonNull(audience));
    }

    /**
     * A consented thread on an active connection, every live turn of it visible. Processing also needs a turn whose
     * author allows AI, and leaves out the words of the others. A human recorded standing does not ask the authors' AI
     * choice and reads no message body.
     */
    private boolean permitted(ItemRef item, SourceReadAudience audience) {
        if (!supports(item)) return false;
        Long threadId = threads.threadId(item);
        if (threadId == null) return false;
        long workspaceId = item.workspaceId();
        var candidate = threads.findConsentedCandidateRow(workspaceId, threadId);
        if (candidate.isEmpty()) return false;
        var thread = candidate.get();
        var team = teamOf(item, thread, connections.findUse(workspaceId, Objects.requireNonNull(item.connectionId())));
        if (team.isEmpty()) return false;
        var source = team.get().source();
        String channelId = thread.getSlackChannelId();
        String threadTs = thread.getSlackThreadTs();
        if (audience == SourceReadAudience.PROCESSING) {
            var projectionResult =
                    projection.threadReadability(workspaceId, thread.getSlackTeamId(), channelId, threadTs);
            return READS.decide(
                            new ItemReadRule.ProjectedThread(source, projectionResult == ThreadReadability.READABLE))
                    .allowed();
        }
        long live = messages.countLiveTurns(workspaceId, thread.getSlackTeamId(), channelId, threadTs);
        if (ItemReadRule.liveRefusal(live).isPresent()) return false;
        long visible = messages.countVisibleTurns(workspaceId, source.threadTeam(), channelId, threadTs);
        return READS.decide(new ItemReadRule.ThreadStanding(source, live, visible))
                .allowed();
    }

    @Override
    public boolean supports(ItemRef item) {
        return item.connectionId() != null
                && IntegrationKind.SLACK.name().equals(item.sourceTool())
                && READS.shape(item, ItemReadRule.Kind.THREAD).isEmpty();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        var ids = new HashMap<Long, ItemRef>();
        var threadIds = threads.threadIds(workspaceId, items);
        for (var item : items) {
            if (item.workspaceId() != workspaceId || !supports(item)) continue;
            var threadId = threadIds.get(item);
            if (threadId != null) ids.put(threadId, item);
        }
        if (ids.isEmpty()) return Map.of();
        Map<Long, ItemLabel> labels = new HashMap<>();
        for (var thread : threads.labels(workspaceId, ids.keySet())) {
            var item = ids.get(thread.getId());
            if (item == null || !Objects.equals(thread.getConnectionId(), item.connectionId())) continue;
            long id = item.itemId();
            labels.put(
                    id,
                    new ItemLabel(
                            id,
                            "Conversation thread",
                            "Conversation thread",
                            "thread",
                            null,
                            thread.getName(),
                            null,
                            IntegrationKind.SLACK));
        }
        return Map.copyOf(labels);
    }

    /**
     * A thread with no live message is removed. A paused channel, a participant who opted out or was erased, or an AI
     * choice that leaves no message to read withholds it. A disconnected workspace cannot see it, and neither can this
     * server once it no longer stores the thread or its words: revoking a channel's consent, retention and erasure
     * delete them, but the thread may still be in Slack.
     */
    @Override
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public Optional<ItemVersion> currentVersion(ItemRef item) {
        return Optional.of(revision(item, connected(item).thread()).version());
    }

    private record Revision(long serverId, ItemVersion version) {}

    private Revision revision(ItemRef item, SlackThreadRepository.SettledCandidateRow thread) {
        switch (projection.threadReadability(
                item.workspaceId(), thread.getSlackTeamId(), thread.getSlackChannelId(), thread.getSlackThreadTs())) {
            case NOT_FOUND -> throw removed();
            case CONSENT_NOT_ACTIVE -> throw participantsRefuse();
            // The turn's current words come back with the next sync. Without them it reads as an empty reply.
            case WORDS_ERASED ->
                throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "A turn's words are not stored yet");
            case READABLE -> {}
        }
        long serverId = providers.findServerId("SLACK", "https://slack.com").orElseThrow(ThreadItemSource::invisible);
        var payload = projection.threadPayload(
                item.workspaceId(), thread.getSlackTeamId(), thread.getSlackChannelId(), thread.getSlackThreadTs());
        return new Revision(serverId, ThreadEvents.version(mapper.writeValueAsBytes(payload), thread.getLastTs()));
    }

    private ItemSnapshot currentSnapshot(ItemRef item) {
        var stored = connected(item);
        var thread = stored.thread();
        var revision = revision(item, thread);
        var roles = messages
                .findThreadMessages(
                        item.workspaceId(),
                        thread.getSlackTeamId(),
                        thread.getSlackChannelId(),
                        thread.getSlackThreadTs(),
                        Pageable.unpaged())
                .stream()
                // A turn without text: its author chose No AI and gets no review.
                .filter(row -> row.text() != null && row.authorAccountId() != null && row.authorSlackUserId() != null)
                .map(row -> new RoleHolder(
                        AboutRole.AUTHOR,
                        new PersonIdentity(
                                revision.serverId(),
                                Objects.requireNonNull(row.authorSlackUserId()),
                                row.slackTeamId()),
                        true,
                        false))
                .distinct()
                .toList();
        return new ItemSnapshot(
                item,
                revision.version(),
                stored.connection(),
                Map.of(),
                roles,
                new ItemLabel(
                        item.itemId(),
                        "Conversation thread",
                        "Conversation thread",
                        "thread",
                        null,
                        thread.getSlackChannelName(),
                        null,
                        IntegrationKind.SLACK));
    }

    private record Connected(SlackThreadRepository.SettledCandidateRow thread, WorkspaceConnectionRef connection) {}

    /** The stored thread of a consented channel, with its active connection. It asks nothing about the participants. */
    private Connected connected(ItemRef item) {
        Long threadId = threads.threadId(item);
        if (!supports(item) || threadId == null) throw invisible();
        var stored = threads.findByWorkspaceIdAndId(item.workspaceId(), threadId)
                .orElseThrow(
                        () -> new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Thread is no longer stored"));
        // Erasing the person who wrote every message clears the thread's last message: its stored words are gone.
        if (stored.getLastTs() == null)
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Thread has no stored messages left");
        var thread = threads.findConsentedCandidateRow(item.workspaceId(), threadId)
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.CONSENT_WITHHELD, "The channel's consent is not active"));
        var use = connections.findUse(item.workspaceId(), Objects.requireNonNull(item.connectionId()));
        var connected = teamOf(item, thread, use).orElseThrow(() -> unusable(use));
        return new Connected(thread, connected.team().ref());
    }

    /** A thread has no state of its own. One with no live message is removed, whatever its participants chose. */
    @Override
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public Map<String, String> currentState(ItemRef item) {
        var thread = connected(item).thread();
        if (messages.countLiveTurns(
                        item.workspaceId(),
                        thread.getSlackTeamId(),
                        thread.getSlackChannelId(),
                        thread.getSlackThreadTs())
                == 0) throw removed();
        return Map.of();
    }

    private static ItemCaptureException removed() {
        return new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Thread was removed");
    }

    /** A thread that nobody else wrote in is withheld, as one whose writers all chose No AI. */
    @Override
    @Transactional(readOnly = true)
    public boolean hasOtherWriters(ItemSnapshot pinned, Set<PersonIdentity> writers) {
        var item = pinned.item();
        var threadId = threads.threadId(item);
        if (threadId == null) throw removed();
        var thread = threads.findConsentedCandidateRow(item.workspaceId(), threadId)
                .orElseThrow(ThreadItemSource::participantsRefuse);
        var refusing = writers.stream().map(PersonIdentity::subject).collect(Collectors.toSet());
        if (messages
                .findThreadMessages(
                        item.workspaceId(),
                        thread.getSlackTeamId(),
                        thread.getSlackChannelId(),
                        thread.getSlackThreadTs(),
                        Pageable.unpaged())
                .stream()
                .allMatch(row -> refusing.contains(row.authorSlackUserId()))) throw participantsRefuse();
        return true;
    }

    private static ItemCaptureException participantsRefuse() {
        return new ItemCaptureException(
                ItemCaptureCode.CONSENT_WITHHELD, "The consent of the thread's participants does not allow it");
    }

    @Transactional(readOnly = true)
    public boolean paused(ItemRef item) {
        var threadId = threads.threadId(item);
        return threadId != null && supports(item) && threads.isPaused(item.workspaceId(), threadId);
    }

    @Transactional(readOnly = true)
    @Override
    public boolean refusedForNow(ItemRef item) {
        Long threadId = threads.threadId(item);
        return supports(item)
                && threadId != null
                && connections
                        .findUse(item.workspaceId(), Objects.requireNonNull(item.connectionId()))
                        .tokenRefused()
                && threads.findConsentedCandidateRow(item.workspaceId(), threadId)
                        .isPresent();
    }

    /** A refused token can be accepted again, so the review waits. A connection that ended shows the thread no more. */
    private static ItemCaptureException unusable(MessageUse use) {
        return use.tokenRefused()
                ? new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Slack refuses the token")
                : invisible();
    }

    private static ItemCaptureException invisible() {
        return new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "Thread is not available");
    }

    private record ConnectedTeam(MessageTeam team, ItemReadRule.ThreadSource source) {}

    /** The connected team, if the thread is of this team and its messages may be used now. */
    private static Optional<ConnectedTeam> teamOf(
            ItemRef item, SlackThreadRepository.SettledCandidateRow thread, MessageUse use) {
        return use.allowed()
                .filter(team -> team.workspaceId() == item.workspaceId()
                        && Objects.equals(item.connectionId(), team.connection().connectionId())
                        && Objects.equals(item.connectionId(), thread.getConnectionId()))
                .filter(team -> ItemReadRule.teamRefusal(team.teamId()).isEmpty())
                .map(team -> new ConnectedTeam(
                        team, new ItemReadRule.ThreadSource(item, team.teamId(), thread.getSlackTeamId())))
                .filter(connected -> READS.threadRefusal(connected.source()).isEmpty());
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested) {
        ItemSnapshot snapshot = currentSnapshot(item);
        if (requested != null && !requested.equals(snapshot.version()))
            throw new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "Thread version changed");
        return snapshot;
    }
}
