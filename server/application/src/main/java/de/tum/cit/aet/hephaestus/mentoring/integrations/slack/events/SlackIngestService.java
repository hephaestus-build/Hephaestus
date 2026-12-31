package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.identity.SlackRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

// Ingest only after active source consent, from the monitoring floor on; person opt-outs still apply.
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackIngestService {

    private static final Logger log = LoggerFactory.getLogger(SlackIngestService.class);

    private final MessageHistory history;
    private final WorkspaceLocks workspaceLocks;
    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackChannelConsentGate consentGate;
    private final SlackParticipantConsentGate participantConsentGate;
    private final SlackMessageRepository messageRepository;
    private final SlackThreadRepository threadRepository;
    private final SlackRosterIdentityResolver identityResolver;
    private final SlackChannelErasure channelErasure;

    /**
     * Fleet-wide capability flag, available by default, bound from
     * {@code hephaestus.integration.slack.channel-messages.enabled}. The first fail-closed layer in front of the
     * per-channel consent gate and the per-person firewall: while {@code false}, channel/group messages are never
     * ingested at all and the conversation review and feedback downstream stays completely dormant.
     */
    private final boolean conversationIngestEnabled;

    private final TransactionTemplate transactionTemplate;

    private final PrivacyJournal journal;

    public SlackIngestService(
            MessageHistory history,
            WorkspaceLocks workspaceLocks,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackChannelConsentGate consentGate,
            SlackParticipantConsentGate participantConsentGate,
            SlackMessageRepository messageRepository,
            SlackThreadRepository threadRepository,
            SlackRosterIdentityResolver identityResolver,
            SlackChannelErasure channelErasure,
            @Value("${hephaestus.integration.slack.channel-messages.enabled:true}") boolean conversationIngestEnabled,
            TransactionTemplate transactionTemplate,
            PrivacyJournal journal) {
        this.journal = journal;
        this.history = history;
        this.workspaceLocks = workspaceLocks;
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.consentGate = consentGate;
        this.participantConsentGate = participantConsentGate;
        this.messageRepository = messageRepository;
        this.threadRepository = threadRepository;
        this.identityResolver = identityResolver;
        this.channelErasure = channelErasure;
        this.conversationIngestEnabled = conversationIngestEnabled;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Stores a channel message in three steps: the consent gates, then the author's name from Slack with no transaction
     * open, then one short write that checks the gates again and holds the channel, because consent can change
     * while Slack answers. Slack is asked only for a message that passes the gates.
     */
    public void ingestChannelMessage(String teamId, String channelId, ChannelMessage message, EventSteps attempt) {
        ingestChannelMessage(teamId, channelId, message, attempt, ignored -> {});
    }

    public void ingestChannelMessage(
            String teamId, String channelId, ChannelMessage message, EventSteps attempt, LongConsumer checkSync) {
        String ts = message.ts();
        String authorSlackUserId = message.authorSlackUserId();
        if (!conversationIngestEnabled) {
            return;
        }
        if (channelId.isEmpty() || ts.isEmpty()) {
            return;
        }
        Long workspaceId = admittedWorkspace(teamId, channelId, ts, authorSlackUserId);
        if (workspaceId == null) {
            refuseReply(teamId, channelId, ts, message.threadTs());
            return;
        }
        // Firewall stamp: an account in this workspace. Native human lookup failure refuses the message.
        String authorName = null;
        if (authorSlackUserId != null && !authorSlackUserId.isBlank()) {
            authorName = identityResolver
                    .displayName(workspaceId, teamId, authorSlackUserId)
                    .orElse(null);
            if (authorName == null) {
                refuseReply(teamId, channelId, ts, message.threadTs());
                return;
            }
        }
        String name = authorName;
        boolean refused = Boolean.TRUE.equals(transactionTemplate.execute(
                status -> refuses(workspaceId, teamId, channelId, message, name, attempt, checkSync)));
        if (refused) refuseReply(teamId, channelId, ts, message.threadTs());
    }

    /** A reply that is not stored. Its thread keeps only that there is one, so that nobody reads "no reply" there. */
    public void refuseReply(String teamId, String channelId, String ts, @Nullable String threadTs) {
        if (threadTs == null || threadTs.isBlank() || threadTs.equals(ts)) return;
        transactionTemplate.executeWithoutResult(status -> storedWorkspace(teamId)
                .ifPresent(
                        workspaceId -> threadRepository.markUnstoredReply(workspaceId, teamId, channelId, threadTs)));
    }

    /** Stores the message. True if its author must not be stored. */
    private boolean refuses(
            long workspaceId,
            String teamId,
            String channelId,
            ChannelMessage message,
            @Nullable String authorName,
            EventSteps attempt,
            LongConsumer checkSync) {
        String ts = message.ts();
        String threadTs = message.threadTs();
        String authorSlackUserId = message.authorSlackUserId();
        if (!stillAdmitted(workspaceId, teamId, channelId, ts, authorSlackUserId)) return true;
        Long authorAccountId = null;
        if (authorSlackUserId != null && !authorSlackUserId.isBlank()) {
            if (!participantConsentGate.admitIngestionWrite(workspaceId, teamId, authorSlackUserId, ts)) return true;
            authorAccountId = identityResolver
                    .humanAccountId(workspaceId, teamId, authorSlackUserId, Objects.requireNonNull(authorName))
                    .orElse(null);
        }
        // Admission can already have stored a membership. A lost job must roll that back even on an early return.
        checkSync.accept(workspaceId);
        if (authorSlackUserId != null && !authorSlackUserId.isBlank() && authorAccountId == null) return true;
        // The channel comes after the person and the workspace, and before the stored event: a disconnect and a purge
        // lock the workspace before its channels, and a channel erasure locks its channel before it deletes its events.
        // Each can commit while this write waits, so the gates decide again under the lock.
        if (!workspaceLocks.holdActive(workspaceId)
                || monitoredChannelRepository
                        .holdForWrite(workspaceId, channelId)
                        .isEmpty()
                || !stillAdmitted(workspaceId, teamId, channelId, ts, authorSlackUserId)) return true;
        if (!attempt.claim("slack.message.ingest")) return false;

        int inserted = messageRepository.insertIfAbsent(
                workspaceId, teamId, channelId, ts, threadTs, authorSlackUserId, authorAccountId, message.text());
        if (inserted > 0) {
            // thread_ts := the reply's parent, or the message's own ts for a thread root.
            String aggregateThreadTs = (threadTs == null || threadTs.isBlank()) ? ts : threadTs;
            threadRepository.upsertOnMessage(workspaceId, teamId, channelId, aggregateThreadTs, ts, authorAccountId);
            log.debug("Ingested Slack message workspace={} channel={} ts={}", workspaceId, channelId, ts);
        }
        return false;
    }

    /** Whether every consent gate still lets the message into the workspace that Slack answered for. */
    private boolean stillAdmitted(
            long workspaceId, String teamId, String channelId, String ts, @Nullable String authorSlackUserId) {
        Long current = admittedWorkspace(teamId, channelId, ts, authorSlackUserId);
        // Another workspace owns the team now. The inbox retries under the current owner.
        if (current != null && current != workspaceId) {
            throw new IllegalStateException("Another Hephaestus workspace owns the Slack workspace now");
        }
        return current != null;
    }

    /** The workspace the message belongs to, if every consent gate lets it in; null otherwise. */
    private @Nullable Long admittedWorkspace(
            String teamId, String channelId, String ts, @Nullable String authorSlackUserId) {
        // Consent gate (single authority): only ACTIVE channels flow content. Fails closed on an absent row.
        // Channels enter the allow-list via bot member_joined_channel registration or the admin directory —
        // never as a side effect of message traffic.
        Optional<Long> workspaceOpt = consentGate.ingestWorkspaceId(teamId, channelId);
        if (workspaceOpt.isEmpty()) {
            return null;
        }
        long workspaceId = workspaceOpt.get();

        // Only the current monitoring period admits new content. A reconciliation watermark can advance
        // past delayed replies to older threads, so it cannot be the live-delivery floor.
        Instant ingestAfter = monitoredChannelRepository
                .readIngestAfter(workspaceId, channelId)
                .orElse(null);
        if (ingestAfter == null || !SlackTs.isAfter(ts, ingestAfter)) return null;

        // Person firewall: an opted-out individual is never stored, even on an ACTIVE channel with the capability on.
        // Deny-if-opted-out / allow-if-absent, keyed on the author's Slack id (an unauthored/blank sender has no
        // person to gate, so it proceeds — it stamps no member id and unions nothing into participant_account_ids).
        if (authorSlackUserId != null
                && !authorSlackUserId.isBlank()
                && !participantConsentGate.ingestionAllowed(workspaceId, teamId, authorSlackUserId)) {
            return null;
        }
        return workspaceId;
    }

    /**
     * The workspace whose stored messages a change applies to. The data of a removed app stays until its erasure date and
     * a reconnect keeps it, so a change that Slack sent before the removal still applies.
     */
    private Optional<Long> storedWorkspace(String teamId) {
        return history.findStoredWorkspaceId(teamId);
    }

    /**
     * Slack {@code message_deleted}: tombstone the stored message (stamp {@code deleted_at}, null its text). Keyed
     * on the deleted message's {@code ts} (the caller passes {@code deleted_ts}, falling back to
     * {@code previous_message.ts}) — NOT the tombstone event's own {@code ts}.
     */
    @Transactional
    public void tombstoneMessage(String teamId, String channelId, Deletion message, EventSteps attempt) {
        String deletedTs = message.ts();
        if (!conversationIngestEnabled || channelId.isEmpty() || deletedTs.isEmpty()) {
            return;
        }
        Optional<Long> workspaceOpt = storedWorkspace(teamId);
        if (workspaceOpt.isEmpty()) {
            return;
        }
        long workspaceId = workspaceOpt.get();
        // Deliberately NOT gated on ACTIVE consent: a message stored while the channel was ACTIVE still exists
        // during PAUSED, and the author's deletion must erase our copy in every state. A channel that was never
        // announced holds no message. No age bound: history reaches back before the announcement. The durable upsert
        // both tombstones an ingested row AND blocks a later insert from resurrecting the content.
        // No participant-firewall check: a tombstone is contentless (text NULL).
        // The locks keep a disconnect from erasing the channel between this check and the tombstone. The workspace
        // comes first, as in a purge, and in any state: a deletion also applies while the workspace is suspended.
        workspaceLocks.holdForErasure(List.of(workspaceId));
        boolean monitored =
                monitoredChannelRepository.holdForWrite(workspaceId, channelId).isPresent();
        if (!monitored
                || monitoredChannelRepository
                        .findConsentAnnouncedAt(workspaceId, teamId, channelId)
                        .isEmpty()) {
            return;
        }
        // Waiting messages share the channel key. Check its owning team before ending any of them.
        if (attempt.claim("slack.message.end-waiting")) channelErasure.endWaiting(workspaceId, channelId, deletedTs);
        if (attempt.claim("slack.message.delete")) {
            messageRepository.tombstone(workspaceId, teamId, channelId, deletedTs, Instant.now());
            logDeletion(workspaceId, teamId, channelId, message);
        }
    }

    private void logDeletion(long workspaceId, String teamId, String channelId, Deletion message) {
        messageRepository.findIdOf(workspaceId, teamId, channelId, message.ts()).ifPresent(id -> {
            Long thread = threadRepository.lockForMessage(workspaceId, id).orElse(null);
            if (thread != null) threadRepository.recount(workspaceId, thread);
            var looks = channelErasure.forgetMessage(workspaceId, teamId, channelId, message, thread);
            record(
                    new StoredMessage(workspaceId, teamId, channelId, message.ts(), id),
                    MessageChange.DELETED,
                    looks.isEmpty() ? List.of(Map.of()) : looks);
        });
    }

    private void logEdit(long workspaceId, String teamId, String channelId, String ts) {
        messageRepository
                .findIdOf(workspaceId, teamId, channelId, ts)
                .ifPresent(id -> record(
                        new StoredMessage(workspaceId, teamId, channelId, ts, id),
                        MessageChange.EDITED,
                        List.of(Map.of())));
    }

    /**
     * An erasure recovery manifest lists each edit and deletion after its recovery point, by the stored row and its place
     * in Slack: a restore brings back the old words. Logged only after commit, by ids alone.
     *
     * @param looks one fact for each of them, with what else it names
     */
    private void record(StoredMessage message, MessageChange change, List<Map<String, Object>> looks) {
        long workspaceId = message.workspaceId();
        channelErasure.invalidateMessage(workspaceId, message.teamId(), message.channelId(), message.ts());
        for (var look : looks) {
            Map<String, Object> refs = new HashMap<>(look);
            refs.putAll(Map.of(
                    "workspaceId",
                    workspaceId,
                    "messageId",
                    message.id(),
                    "change",
                    change,
                    "slackTeamId",
                    new NativeId(message.teamId()),
                    "channelId",
                    new NativeId(message.channelId()),
                    "message",
                    new NativeId(message.ts())));
            journal.record(PrivacyJournalKind.SLACK_MESSAGE_CHANGED, Map.copyOf(refs));
        }
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "slack.message_changed")
                .addKeyValue("workspace.id", workspaceId)
                .addKeyValue("slack.message.id", message.id())
                .addKeyValue("slack.message.change", change.name())
                .log("A Slack message was changed in Slack"));
    }

    private record StoredMessage(long workspaceId, String teamId, String channelId, String ts, long id) {}

    /** How the author changed a stored message in Slack, as the erasure recovery manifest names it. */
    enum MessageChange {
        EDITED,
        DELETED
    }

    /** A message as posted in a channel. {@code threadTs} is null for a message outside a thread. */
    public record ChannelMessage(
            String ts,
            @Nullable String threadTs,
            @Nullable String authorSlackUserId,
            @Nullable String text) {}

    /** A deleted message. {@code threadTs} is null for a message outside a thread, or if Slack did not say. */
    public record Deletion(String ts, @Nullable String threadTs) {
        String rootTs() {
            return threadTs == null || threadTs.isBlank() ? ts : threadTs;
        }
    }

    /** One edit of a message: the message's own fields as edited, and {@code editedTs}, Slack's time of the edit. */
    public record Edit(
            String ts,
            @Nullable String threadTs,
            @Nullable String authorSlackUserId,
            @Nullable String text,
            @Nullable String editedTs) {}

    /**
     * Slack {@code message_changed}: replace the stored text with the edited body ({@code event.message}) and
     * stamp {@code edited_at}. Durable against out-of-order delivery, at parity with the tombstone: when the base
     * insert has not yet arrived (a NAK-redelivered reorder), the edited body is routed back through the fully-gated
     * {@link #ingestChannelMessage} so it is stored durably AND consent-safely (consent + monitoring period +
     * participant firewall + identity stamp), rather than lost. A no-op when the row is tombstoned (never
     * resurrected) or holds a later edit. Honors the channel-ingest kill switch, like ingest and tombstone.
     */
    public void editMessage(String teamId, String channelId, Edit edit, EventSteps attempt) {
        editMessage(teamId, channelId, edit, attempt, ignored -> {});
    }

    public void editMessage(String teamId, String channelId, Edit edit, EventSteps attempt, LongConsumer checkSync) {
        String ts = edit.ts();
        String threadTs = edit.threadTs();
        String authorSlackUserId = edit.authorSlackUserId();
        String text = edit.text();
        String editedTs = edit.editedTs();
        // Without the edit's own time a change cannot be ordered: Slack also sends message_changed for a new reply
        // or an unfurl, which edit nothing.
        Instant editedAt = instantOf(editedTs);
        if (!conversationIngestEnabled || channelId.isEmpty() || ts.isEmpty() || editedAt == null) {
            return;
        }
        Optional<Long> workspaceOpt = storedWorkspace(teamId);
        if (workspaceOpt.isEmpty()) {
            return;
        }
        long workspaceId = workspaceOpt.get();

        // Normal case: the base row exists -> scoped UPDATE swaps in the edited text. The deleted_at IS NULL guard in
        // applyEdit means a delete-then-edit reorder no-ops (updated == 0, row present) and never resurrects a
        // tombstone. existsBy then distinguishes a TOMBSTONED row (updated == 0 but present -> skip) from a
        // genuinely-absent one (re-ingest).
        String step = "slack.message.edit";
        boolean absent = Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            checkSync.accept(workspaceId);
            boolean present = messageRepository.existsByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackTs(
                    workspaceId, teamId, channelId, ts);
            if (present
                    && attempt.claim(step)
                    && messageRepository.applyEdit(workspaceId, teamId, channelId, ts, text, editedAt) > 0) {
                logEdit(workspaceId, teamId, channelId, ts);
            }
            return !present;
        }));
        if (!absent) {
            return;
        }
        // Edit raced ahead of a NAK-redelivered base insert. The full ingest asks Slack for the author's name with no
        // transaction open, then writes.
        ingestChannelMessage(
                teamId, channelId, new ChannelMessage(ts, threadTs, authorSlackUserId, text), attempt, checkSync);
        // Stamp edited_at (insertIfAbsent does not): a row born from message_changed genuinely is an edited message,
        // so the projector's `edited` flag reads true. Idempotent second write on the now-present row.
        transactionTemplate.executeWithoutResult(status -> {
            checkSync.accept(workspaceId);
            // A base insert that won the race stored the old words, which this edit replaces.
            if (attempt.claim(step)
                    && messageRepository.applyEdit(workspaceId, teamId, channelId, ts, text, editedAt) > 0)
                logEdit(workspaceId, teamId, channelId, ts);
        });
    }

    /**
     * The text of a stored message as Slack shows it now, for an edit whose event was lost. Changes only a stored row:
     * unlike {@link #editMessage}, it never ingests, so it may run on history below the watermark.
     */
    @Transactional
    public void refreshEdit(long workspaceId, String teamId, String channelId, Edit edit, EventSteps attempt) {
        Instant editedAt = instantOf(edit.editedTs());
        if (conversationIngestEnabled
                && editedAt != null
                && attempt.claim("slack.message.refresh")
                && messageRepository.applyEdit(
                                workspaceId,
                                teamId,
                                channelId,
                                edit.ts(),
                                Objects.requireNonNullElse(edit.text(), ""),
                                editedAt)
                        > 0) {
            logEdit(workspaceId, teamId, channelId, edit.ts());
        }
    }

    private static @Nullable Instant instantOf(@Nullable String ts) {
        Long micros = SlackTs.toEpochMicros(ts);
        return micros == null ? null : Instant.ofEpochSecond(micros / 1_000_000L, (micros % 1_000_000L) * 1_000L);
    }

    /**
     * Channel erasure, from an admin's revoke or Slack's {@code channel_deleted}: {@link SlackChannelErasure} revokes
     * consent and deletes the channel's content now, rather than waiting for the retention sweep.
     */
    @Transactional
    public void eraseChannel(long workspaceId, String channelId, Instant erasedAt, EventSteps attempt) {
        if (!attempt.claim("slack.channel.erase")) return;
        channelErasure.erase(workspaceId, channelId, erasedAt);
    }

    /** Slack deleted a channel that Hephaestus does not list or already erased: only its stored events can be left. */
    @Transactional
    public void deleteChannelEvents(long workspaceId, String channelId) {
        channelErasure.deleteEvents(workspaceId, channelId);
    }
}
