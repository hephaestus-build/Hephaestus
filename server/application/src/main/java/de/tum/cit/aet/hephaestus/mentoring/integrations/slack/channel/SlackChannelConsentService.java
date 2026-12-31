package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEvent;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.PauseReason;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService.SlackConversationInfo;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.AgentContextChangedEvent;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Nothing is ingested before the consent announcement is confirmed; the channel's recent history is then read too.
 * Resume starts at the resume instant, so a pause stays unread.
 * Revocation erases raw and derived content; registration starts a new consent setup.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelConsentService {

    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackChannelConsentEventRepository consentEventRepository;
    private final SlackIngestService ingestService;
    private final SlackMessageService slackMessageService;
    private final MessageTeams slackConnections;
    private final ConnectionLocks locks;
    private final SlackChannelLocks channelLocks;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final SlackChannelJoinActions joins;
    private final SlackConsentActions announcements;

    /**
     * A resume releases paused reviews in this transaction. Both a first activation and a resume start a history
     * sync after commit, when the sync can read the active channel.
     */
    public record SlackChannelActivatedEvent(
            long workspaceId, String slackChannelId, long channelRowId, boolean resumed) {}

    public SlackChannelConsentService(
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackChannelConsentEventRepository consentEventRepository,
            SlackIngestService ingestService,
            SlackMessageService slackMessageService,
            MessageTeams slackConnections,
            ConnectionLocks locks,
            SlackChannelLocks channelLocks,
            TransactionTemplate transactionTemplate,
            ApplicationEventPublisher eventPublisher,
            SlackChannelJoinActions joins,
            SlackConsentActions announcements) {
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.consentEventRepository = consentEventRepository;
        this.ingestService = ingestService;
        this.slackMessageService = slackMessageService;
        this.slackConnections = slackConnections;
        this.locks = locks;
        this.channelLocks = channelLocks;
        this.transactionTemplate = transactionTemplate;
        this.eventPublisher = eventPublisher;
        this.joins = joins;
        this.announcements = announcements;
    }

    private SlackMonitoredChannelDTO describe(SlackMonitoredChannel channel) {
        return SlackMonitoredChannelDTO.from(
                channel, slackConnections.findActive(channel.getWorkspaceId()).orElse(null));
    }

    /** All allow-listed channels for the workspace with their consent state. */
    @Transactional(readOnly = true)
    public List<SlackMonitoredChannelDTO> listChannels(long workspaceId) {
        var team = slackConnections.findActive(workspaceId).orElse(null);
        return monitoredChannelRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .map(channel -> SlackMonitoredChannelDTO.from(channel, team))
                .toList();
    }

    /** The immutable consent-transition audit trail of one channel (oldest first). */
    @Transactional(readOnly = true)
    public List<SlackChannelConsentEventDTO> listConsentEvents(long workspaceId, String slackChannelId) {
        // 404 if the channel is not allow-listed in this workspace (also enforces workspace isolation).
        if (monitoredChannelRepository
                .findByWorkspaceIdAndSlackChannelId(workspaceId, slackChannelId)
                .isEmpty()) {
            throw new EntityNotFoundException("Slack channel", slackChannelId);
        }
        return consentEventRepository
                .findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(workspaceId, slackChannelId)
                .stream()
                .map(SlackChannelConsentEventDTO::from)
                .toList();
    }

    /**
     * Allow-list a channel (idempotent on the natural key). Creates a {@code PENDING} row on first registration,
     * refreshes the channel name on repeated registration, and turns a previously {@code REVOKED} row back into
     * {@code PENDING} so the admin can set it up again after erasure.
     *
     * <p>The remote Slack lookups for channel metadata run <em>before</em> the transaction so no
     * pooled connection is held across rate-limited network I/O; the DB writes then commit in one short transaction.
     *
     * @return the registration outcome, carrying whether the channel was new (201) or already listed (200)
     */
    public RegistrationOutcome register(
            long workspaceId, String slackChannelId, @Nullable String channelName, EventSteps attempt) {
        var source = slackConnections
                .findActive(workspaceId)
                .filter(team -> !team.teamId().isBlank())
                // Registration needs an ACTIVE Slack connection to know which Slack team this channel belongs to.
                .orElseThrow(() -> new EntityNotFoundException("Slack connection", Long.toString(workspaceId)));

        String teamId = source.teamId();
        var lookup = slackMessageService.lookupConversation(workspaceId, slackChannelId);
        SlackConversationInfo info = lookup == null ? null : lookup.orElse(null);
        boolean needsJoin = info != null && !info.privateChannel() && !info.member() && !info.archived();
        String resolvedName = resolveName(channelName, info);

        return connected(workspaceId, teamId, source.connection().connectionId(), () -> {
            var existing = channelLocks.hold(workspaceId, slackChannelId).orElse(null);
            var binding = existing == null ? null : existing.getConnectionId();
            if (existing != null
                    && (!teamId.equals(existing.getSlackTeamId())
                            || (binding != null
                                    && binding != source.connection().connectionId())))
                throw new EntityNotFoundException("Slack connection", Long.toString(workspaceId));
            if (!attempt.claim("slack.channel.register." + workspaceId + "." + slackChannelId)) {
                if (existing == null) throw new EntityNotFoundException("Slack channel", slackChannelId);
                return new RegistrationOutcome(describe(existing), false);
            }
            if (existing != null) {
                if (binding != null) return applyExistingRegistrationInTx(existing, resolvedName);
                // An unproven import cannot acquire a connection. Replace only the empty monitor after revocation.
                if (monitoredChannelRepository.discardUnbound(workspaceId, slackChannelId, teamId) != 1)
                    throw new EntityNotFoundException("Slack connection", Long.toString(workspaceId));
            }
            SlackMonitoredChannel channel = new SlackMonitoredChannel();
            channel.setWorkspaceId(workspaceId);
            channel.setSlackTeamId(teamId);
            channel.setConnectionId(source.connection().connectionId());
            channel.setSlackChannelId(slackChannelId);
            channel.setChannelName(resolvedName);
            channel.setConsentState(ConsentState.PENDING);
            SlackMonitoredChannel saved = monitoredChannelRepository.save(channel);
            var registered = recordAudit(
                    workspaceId,
                    slackChannelId,
                    existing == null ? null : ConsentState.REVOKED,
                    ConsentState.PENDING,
                    null);
            if (needsJoin) joins.enqueue(saved, Objects.requireNonNull(registered.getId()));
            return new RegistrationOutcome(describe(saved), existing == null);
        });
    }

    /** DB-only tail of a registration that found an existing row; must run inside the caller's transaction. */
    private RegistrationOutcome applyExistingRegistrationInTx(
            SlackMonitoredChannel channel, @Nullable String resolvedName) {
        long workspaceId = channel.getWorkspaceId();
        String slackChannelId = channel.getSlackChannelId();
        boolean changed = updateChannelName(channel, resolvedName);
        if (channel.getConsentState() == ConsentState.REVOKED) {
            ConsentState from = channel.getConsentState();
            requireAllowed(from, ConsentState.PENDING, slackChannelId);
            channel.setConsentState(ConsentState.PENDING);
            channel.setConsentAnnouncedAt(null);
            channel.setIngestAfter(null);
            channel.setConsentAnnouncementId(null);
            channel.forgetReadersNotice();
            channel.setLastSyncError(null);
            monitoredChannelRepository.save(channel);
            var registered = recordAudit(
                    workspaceId, channel.getSlackChannelId(), from, ConsentState.PENDING, "channel re-added");
            joins.enqueue(channel, Objects.requireNonNull(registered.getId()));
            return new RegistrationOutcome(describe(channel), false);
        }
        if (changed) {
            monitoredChannelRepository.save(channel);
        }
        return new RegistrationOutcome(describe(channel), false);
    }

    /**
     * Transition a channel to {@code target}, running the guarded state machine: validate the edge, queue activation or erase on revoke, and append the immutable audit row. A same-state request is an
     * idempotent no-op.
     *
     * @return the channel's DTO after the transition
     * @throws EntityNotFoundException            if the channel is not allow-listed in this workspace (404)
     * @throws SlackChannelConsentViolationException if the edge is not permitted (409)
     */
    public SlackMonitoredChannelDTO transition(
            long workspaceId, String slackChannelId, ConsentState target, @Nullable String reason) {
        if (!SlackChannelConsentTarget.supports(target))
            throw new SlackChannelConsentViolationException("Choose ACTIVE, PAUSED or REVOKED.");
        var channel = monitoredChannelRepository
                .findByWorkspaceIdAndSlackChannelId(workspaceId, slackChannelId)
                .orElseThrow(() -> new EntityNotFoundException("Slack channel", slackChannelId));
        Supplier<SlackMonitoredChannelDTO> change = () -> transitionInTx(workspaceId, slackChannelId, target, reason);
        return target == ConsentState.ACTIVE
                ? connected(workspaceId, channel.getSlackTeamId(), channel.getConnectionId(), change)
                : inTx(change);
    }

    /**
     * Ends the channel that the admin saw. It compares under the lock of the channel, so it never ends one that was
     * included again since.
     *
     * @param version {@link ConnectionChannelDTO#version}
     */
    public void end(long workspaceId, String slackChannelId, String version) {
        runInTx(() -> {
            var channel = channelLocks
                    .hold(workspaceId, slackChannelId)
                    .orElseThrow(() -> new EntityNotFoundException("Slack channel", slackChannelId));
            if (channel.getConsentState() == ConsentState.REVOKED) return;
            if (!ConnectionChannelDTO.version(channel).equals(version)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "This channel changed after the list was loaded. Reload and try again.");
            }
            transitionInTx(workspaceId, slackChannelId, ConsentState.REVOKED, null);
        });
    }

    private SlackMonitoredChannelDTO transitionInTx(
            long workspaceId, String channelId, ConsentState target, @Nullable String reason) {
        var channel = channelLocks
                .hold(workspaceId, channelId)
                .orElseThrow(() -> new EntityNotFoundException("Slack channel", channelId));
        var from = channel.getConsentState();
        if (from == target || (from == ConsentState.ACTIVATING && target == ConsentState.ACTIVE))
            return describe(channel);
        boolean firstActivation =
                target == ConsentState.ACTIVE && (from == ConsentState.PENDING || from == ConsentState.FAILED);
        ConsentState next = firstActivation ? ConsentState.ACTIVATING : target;
        requireAllowed(from, next, channelId);
        if (firstActivation) {
            if (channel.getConsentAnnouncementId() == null) channel.setConsentAnnouncementId(UUID.randomUUID());
            channel.setConsentState(ConsentState.ACTIVATING);
            monitoredChannelRepository.save(channel);
            var request = recordAudit(workspaceId, channelId, from, ConsentState.ACTIVATING, reason);
            if (from == ConsentState.PENDING) joins.enqueue(channel, Objects.requireNonNull(request.getId()));
            announcements.enqueue(channel, request, from == ConsentState.FAILED);
            return describe(channel);
        }
        switch (target) {
            case ACTIVE -> {
                Instant resumedAt = Instant.now();
                channel.setIngestAfter(resumedAt);
                channel.setLastHistorySyncedTs(SlackTs.ofInstant(resumedAt));
                channel.setHistorySyncedAt(null);
                channel.setLastSyncError(null);
                // Nothing reads the pause, or what was still unread before it.
                channel.setHistoryGapTs(SlackTs.ofInstant(resumedAt));
                channel.setConsentState(ConsentState.ACTIVE);
                channel.setPauseReason(null);
                channel.setArchivedAt(null);
                monitoredChannelRepository.save(channel);
                eventPublisher.publishEvent(
                        new SlackChannelActivatedEvent(workspaceId, channelId, channel.getId(), true));
            }
            case PAUSED -> {
                channel.setConsentState(ConsentState.PAUSED);
                channel.setPauseReason(PauseReason.ADMIN);
                monitoredChannelRepository.save(channel);
            }
            case REVOKED -> {
                ingestService.eraseChannel(workspaceId, channelId, Instant.now(), EventSteps.untracked());
                announcements.cancel(workspaceId, channelId);
                channel.setConsentState(ConsentState.REVOKED);
                channel.forgetReadersNotice();
                channel.setPauseReason(null);
                channel.setArchivedAt(null);
                channel.setLastSyncError(null);
            }
            case PENDING, ACTIVATING, FAILED -> throw new IllegalStateException("Not a requested consent state");
        }
        recordAudit(workspaceId, channelId, from, target, reason);
        return describe(channel);
    }

    /** Whether the channel was told that everyone who can open it can read its threads. */
    @Transactional(readOnly = true)
    public boolean readersTold(long workspaceId, String slackChannelId) {
        return monitoredChannelRepository
                .findByWorkspaceIdAndSlackChannelId(workspaceId, slackChannelId)
                .filter(channel -> channel.getReadersNoticeAt() != null)
                .isPresent();
    }

    /**
     * Asks to post the notice about who can read these channels. Until Slack confirms the post, a channel stays as it
     * is. A channel that was told, whose post is on its way, or that is not active does not change, so a repeated
     * request posts nothing twice.
     *
     * @throws EntityNotFoundException if one of the channels is not on the list or belongs to an earlier connection; then no
     *     channel gets a post
     */
    public List<SlackMonitoredChannelDTO> postReadersNotice(long workspaceId, Collection<String> slackChannelIds) {
        var ids = new TreeSet<>(slackChannelIds);
        var known = monitoredChannelRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId).stream()
                .collect(Collectors.toMap(SlackMonitoredChannel::getSlackChannelId, Function.identity()));
        for (String id : ids) if (!known.containsKey(id)) throw new EntityNotFoundException("Slack channel", id);
        // One transaction for all channels: a refusal of the last one takes back the request of the first one.
        // Retention and erasure lock the channels of a workspace in the order of their row ids, so this does too.
        return inTx(() -> ids.stream()
                .sorted(Comparator.comparing(
                        id -> Objects.requireNonNull(known.get(id)).getId()))
                .map(id -> {
                    var channel = Objects.requireNonNull(known.get(id));
                    return connected(
                            workspaceId,
                            channel.getSlackTeamId(),
                            channel.getConnectionId(),
                            () -> askReadersNoticeInTx(workspaceId, id));
                })
                .toList());
    }

    private SlackMonitoredChannelDTO askReadersNoticeInTx(long workspaceId, String channelId) {
        var channel = channelLocks
                .hold(workspaceId, channelId)
                .orElseThrow(() -> new EntityNotFoundException("Slack channel", channelId));
        if (channel.getConsentState() != ConsentState.ACTIVE
                || channel.getReadersNoticeAt() != null
                || channel.getReadersNoticeRequestId() != null) return describe(channel);
        var request = recordAudit(
                workspaceId,
                channelId,
                ConsentState.ACTIVE,
                ConsentState.ACTIVE,
                "Asked to post the notice about who can read the channel");
        if (channel.getConsentAnnouncementId() == null) channel.setConsentAnnouncementId(UUID.randomUUID());
        channel.setReadersNoticeRequestId(Objects.requireNonNull(request.getId()));
        channel.setReadersNoticeFailed(false);
        monitoredChannelRepository.save(channel);
        announcements.enqueueReadersNotice(channel, request);
        return describe(channel);
    }

    private <T> T connected(long workspaceId, String teamId, @Nullable Long connectionId, Supplier<T> work) {
        return inTx(() -> {
            // An admin's choice about a channel does not depend on the token, only on the connection that owns the
            // monitor.
            boolean connected =
                    locks.holdActive(workspaceId, IntegrationKind.SLACK).isPresent()
                            && slackConnections
                                    .findActive(workspaceId)
                                    .filter(team -> team.teamId().equals(teamId)
                                            && Long.valueOf(team.connection().connectionId())
                                                    .equals(connectionId))
                                    .isPresent();
            if (!connected) throw new EntityNotFoundException("Slack connection", Long.toString(workspaceId));
            return work.get();
        });
    }

    /** Run {@code work} in one short DB-only transaction (remote Slack calls happen before it, never inside). */
    private <T> T inTx(Supplier<T> work) {
        T result = transactionTemplate.execute(status -> work.get());
        if (result == null) {
            throw new IllegalStateException("Transactional Slack consent operation returned no result");
        }
        return result;
    }

    private SlackChannelConsentEvent recordAudit(
            long workspaceId,
            String slackChannelId,
            @Nullable ConsentState from,
            ConsentState to,
            @Nullable String reason) {
        return recordAudit(
                workspaceId,
                slackChannelId,
                from,
                to,
                reason,
                SecurityUtils.getCurrentAccountId().orElse(null));
    }

    private SlackChannelConsentEvent recordAudit(
            long workspaceId,
            String slackChannelId,
            @Nullable ConsentState from,
            ConsentState to,
            @Nullable String reason,
            @Nullable Long actorAccountId) {
        var saved = consentEventRepository.save(
                new SlackChannelConsentEvent(workspaceId, slackChannelId, from, to, actorAccountId, reason));
        if (to == ConsentState.PAUSED || to == ConsentState.REVOKED) {
            // A running Hephaestus turn may hold the channel's threads in its context folder.
            eventPublisher.publishEvent(new AgentContextChangedEvent(workspaceId));
        }
        return saved;
    }

    /** Transition guard. The same-state case ({@code from == target}) is already handled as an idempotent no-op by callers. */
    private static void requireAllowed(ConsentState from, ConsentState target, String slackChannelId) {
        boolean allowed = switch (from) {
            case PENDING, FAILED -> target == ConsentState.ACTIVATING || target == ConsentState.REVOKED;
            case ACTIVATING ->
                target == ConsentState.ACTIVE || target == ConsentState.FAILED || target == ConsentState.REVOKED;
            case ACTIVE -> target == ConsentState.PAUSED || target == ConsentState.REVOKED;
            case PAUSED -> target == ConsentState.ACTIVE || target == ConsentState.REVOKED;
            case REVOKED -> target == ConsentState.PENDING;
        };
        if (!allowed) {
            throw new SlackChannelConsentViolationException("The Slack channel " + slackChannelId
                    + " cannot change its consent state from " + from + " to " + target + ".");
        }
    }

    private static @Nullable String resolveName(@Nullable String fallbackName, @Nullable SlackConversationInfo info) {
        if (info != null && info.channelName() != null && !info.channelName().isBlank()) {
            return info.channelName();
        }
        return fallbackName == null || fallbackName.isBlank() ? null : fallbackName;
    }

    private static boolean updateChannelName(SlackMonitoredChannel channel, @Nullable String channelName) {
        if (channelName == null || channelName.isBlank() || channelName.equals(channel.getChannelName())) {
            return false;
        }
        channel.setChannelName(channelName);
        return true;
    }

    /** Whether {@link #register} added a new channel (201) or found an existing one (200). */
    public record RegistrationOutcome(SlackMonitoredChannelDTO channel, boolean created) {}

    // --- platform-event wrappers (Slack channel-lifecycle handlers) ---
    //
    // Unlike transition(), these are guard-first and NEVER throw: a Slack channel-lifecycle event (the bot removed,
    // a channel archived/deleted/renamed) arrives asynchronously off the inbox consumer with no admin actor and no
    // opportunity to surface a 404/409 to anyone. Each wrapper re-reads the row inside its own short transaction,
    // changes no channel if the row is absent or the edge does not apply, and otherwise performs the same side effect +
    // audit write as the corresponding transition() edge would.

    /**
     * {@code channel_archive} / {@code channel_left} (and the {@code group_*} equivalents): stop ingestion but
     * keep stored data. Active channels pause; an activation in progress fails and must be retried after the
     * channel is available again.
     *
     * <p>An event from before an admin last asked for the channel describes the time before that request, so it changes
     * nothing. The sync pauses the channel if Slack still does not let Hephaestus read it.
     *
     * @param occurredAt when the channel became unavailable, or null when Slack names no time
     */
    public void pauseForPlatformEvent(
            long workspaceId,
            String slackChannelId,
            @Nullable Instant occurredAt,
            PauseReason cause,
            String reason,
            EventSteps attempt) {
        runInTx(() -> {
            var channel = channelLocks.hold(workspaceId, slackChannelId).orElse(null);
            if (!attempt.claim("slack.channel.pause." + workspaceId + "." + slackChannelId)) return;
            if (channel == null || channel.getConsentState() == ConsentState.REVOKED) return;
            var from = channel.getConsentState();
            boolean reads = from == ConsentState.ACTIVE || from == ConsentState.ACTIVATING;
            if (!reads && cause != PauseReason.ARCHIVED) return;
            var requestedAt = consentEventRepository.findLatestReadRequestTime(workspaceId, slackChannelId);
            if (occurredAt != null && requestedAt != null && occurredAt.isBefore(requestedAt)) return;
            if (cause == PauseReason.ARCHIVED) channel.setArchivedAt(occurredAt == null ? Instant.now() : occurredAt);
            if (!reads) {
                monitoredChannelRepository.save(channel);
                return;
            }
            var next = from == ConsentState.ACTIVATING ? ConsentState.FAILED : ConsentState.PAUSED;
            channel.setConsentState(next);
            if (next == ConsentState.PAUSED) channel.setPauseReason(cause);
            monitoredChannelRepository.save(channel);
            if (from == ConsentState.ACTIVATING) announcements.cancel(workspaceId, slackChannelId);
            recordAudit(workspaceId, slackChannelId, from, next, reason, null);
        });
    }

    /**
     * What Slack says about the archive now, without a change of the pause: a channel that was restored stays paused
     * until an admin resumes it, and the page then says why.
     *
     * @param archivedAt when Slack was asked and named the channel archived, or null when it is not archived
     */
    public void recordArchived(long workspaceId, String slackChannelId, @Nullable Instant archivedAt) {
        runInTx(() -> channelLocks
                .hold(workspaceId, slackChannelId)
                .filter(channel -> channel.getConsentState() != ConsentState.REVOKED)
                .filter(channel -> (channel.getArchivedAt() == null) != (archivedAt == null))
                .ifPresent(channel -> {
                    channel.setArchivedAt(archivedAt);
                    monitoredChannelRepository.save(channel);
                }));
    }

    /**
     * {@code channel_deleted}: the channel and its Slack-side data are gone, so erase our copy too — the same
     * single choke point ({@link SlackIngestService#eraseChannel}) as {@code * → REVOKED} via {@link #transition}.
     * If the channel was never allow-listed or is already {@code REVOKED}, only its stored events go: a join of the app
     * that still waits would list the deleted channel. A join that is stored right now holds the connection, so a
     * deletion that finds no row waits for it and looks again.
     */
    public void revokeForPlatformEvent(
            long workspaceId, String slackChannelId, Instant erasedAt, String reason, EventSteps attempt) {
        runInTx(() -> {
            SlackMonitoredChannel channel = channelLocks
                    .hold(workspaceId, slackChannelId)
                    .or(() -> {
                        var _ = locks.holdActive(workspaceId, IntegrationKind.SLACK);
                        return channelLocks.hold(workspaceId, slackChannelId);
                    })
                    .orElse(null);
            if (!attempt.claim("slack.channel.revoke." + workspaceId + "." + slackChannelId)) return;
            if (channel == null || channel.getConsentState() == ConsentState.REVOKED) {
                ingestService.deleteChannelEvents(workspaceId, slackChannelId);
                return;
            }
            ConsentState from = channel.getConsentState();
            ingestService.eraseChannel(workspaceId, slackChannelId, erasedAt, attempt);
            announcements.cancel(workspaceId, slackChannelId);
            recordAudit(workspaceId, slackChannelId, from, ConsentState.REVOKED, reason, null);
        });
    }

    /**
     * {@code channel_rename} / {@code group_rename}: heal the stale {@code channel_name} so the admin UI and audit
     * trail stop showing a name Slack no longer uses. Not a consent transition — no audit row. No-op for a blank
     * name or a channel that is not allow-listed (the bulk update simply touches 0 rows).
     */
    public void renameChannel(
            long workspaceId, String slackChannelId, @Nullable String channelName, EventSteps attempt) {
        if (channelName == null || channelName.isBlank()) {
            return;
        }
        runInTx(() -> {
            var _ = channelLocks.hold(workspaceId, slackChannelId);
            if (attempt.claim("slack.channel.rename." + workspaceId + "." + slackChannelId)) {
                monitoredChannelRepository.updateChannelName(workspaceId, slackChannelId, channelName);
            }
        });
    }

    /** Run a DB-only side effect in one short transaction; never returns a value (platform-event wrappers only). */
    private void runInTx(Runnable work) {
        transactionTemplate.executeWithoutResult(status -> work.run());
    }
}
