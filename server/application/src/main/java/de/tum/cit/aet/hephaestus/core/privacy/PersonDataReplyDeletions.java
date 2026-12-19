package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.RestoreScope;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataReplyDeletion.Outcome;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The replies that a person's erasure deletes in Slack (#5447), kept on the request: which ones its admission froze, what
 * each delete came to, and which ones an administrator resolved. The erasure reads this record, never the live rows
 * that named a reply, so a disconnect, a retention or a source erasure during the wait changes nothing it decides.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonDataReplyDeletions {
    static final String KEY_PREFIX = "erasure-reply:";
    static final String LANE_PREFIX = "slack-reply-delete:";
    /** How long a waiting request rests between two cheap checks of its deletes. */
    static final Duration CHECK_AGAIN = Duration.ofSeconds(30);
    /**
     * The erasure's cap on one Slack removal: a reply delete's bounded retry ends 24 hours after its first delete, and
     * the wait for a mentor post's removal ends 24 hours after its enqueue ({@link PersonDataExternalRemovals}).
     */
    static final Duration LIMIT = Duration.ofHours(24);
    /** The cap is {@link #LIMIT}; this only keeps the outbox from ending the action first. */
    private static final int MAX_ATTEMPTS = 1_000;

    private final JdbcTemplate jdbc;
    private final AgentActions actions;
    private final ObjectMapper mapper;
    private final PrivacyJournal journal;
    private final PersonDataExternalRemovals removals;

    /** What the erasure step of the frozen replies does on this pass. */
    enum Gate {
        /** Every frozen reply is gone, or an administrator resolved it. */
        READY,
        /** A delete may still run. */
        WAITING,
        /** Every delete ended, and one reply is neither gone nor resolved. */
        NEEDS_ADMINISTRATOR
    }

    /**
     * What a recovery run's replayed facts say about the person's frozen replies. A resolution covers a reply whose delete
     * failed: the restored rows show that failure, so a later Resume listed it. A reply with no outcome had no delete in
     * the restored timeline, so only a settled fact that names its {@link #digest} covers it (#5979).
     *
     * @param settledReplies the digests of every reply that a replayed settled fact names
     */
    record Evidence(boolean resolution, Set<String> settledReplies) {
        Evidence {
            settledReplies = Set.copyOf(settledReplies);
        }
    }

    /**
     * The most digests that one settled fact carries, about 34 kB of references. An erasure with more settled replies
     * records several facts, so no fact is truncated and each fits a journal row and a manifest line.
     */
    static final int DIGESTS_PER_FACT = 500;

    /** One frozen reply as the request records it. */
    record Reply(
            long workspaceId,
            String locator,
            @Nullable Outcome outcome,
            @Nullable Instant resolvedAt) {
        boolean removed() {
            return outcome != null && outcome.removed();
        }

        /** The delete ended, the reply may still be in Slack, and nobody has resolved it yet. */
        boolean needsAdministrator() {
            return outcome != null && !outcome.removed() && resolvedAt == null;
        }
    }

    /** The payload of a {@link ActionKind#SLACK_REPLY_DELETE} action: the reply record, and nothing about the reply. */
    record Payload(UUID reply) {}

    /** The reply that an action deletes, as its attempt starts. */
    record Attempt(long workspaceId, String locator, Instant deadline, Instant now) {}

    /**
     * Records the frozen replies, enqueues one delete for each that has no outcome yet, and says what the erasure step
     * does. Runs under the request lock in the step's transaction: the request row, then the outbox action, then the
     * erasure's feedback (`transactions.mdx` § 6). A recovery run ({@code recovery} not null) enqueues nothing and never
     * waits, because no outbox runs during it: a reply that is not gone needs the replayed facts' evidence.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Gate gate(UUID request, PersonDataSelection frozen, @Nullable Evidence recovery) {
        for (var row : frozen.rows()) {
            long workspace = Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id")));
            String locator = Objects.requireNonNull(row.columns().get("locator"));
            if (!SlackReplyDeletion.namesMessage(locator)) continue;
            jdbc.update(
                    "INSERT INTO person_data_reply_deletion(id,request_id,workspace_id,locator,created_at)"
                            + " VALUES (?,?,?,?,clock_timestamp()) ON CONFLICT (request_id,locator) DO NOTHING",
                    UUID.randomUUID(),
                    request,
                    workspace,
                    locator);
        }
        if (recovery == null)
            jdbc.query(
                            "SELECT id,workspace_id FROM person_data_reply_deletion WHERE request_id=? AND outcome IS NULL"
                                    + " ORDER BY created_at,id",
                            (rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getLong(2)},
                            request)
                    .forEach(open -> enqueue(request, (UUID) open[0], (Long) open[1]));
        else {
            if (recovery.resolution()) resolveFailedDeletes(request);
            // Only the replies that a settled fact names: the restore can hold a reply that the original erasure never
            // froze, for example one whose rows retention removed before it ran.
            if (!recovery.settledReplies().isEmpty())
                jdbc
                        .query(
                                "SELECT id,workspace_id,locator FROM person_data_reply_deletion WHERE request_id=?"
                                        + " AND resolved_at IS NULL AND outcome IS NULL",
                                (rs, n) -> new Object[] {
                                    rs.getObject(1, UUID.class), digest(rs.getLong(2), rs.getString(3))
                                },
                                request)
                        .stream()
                        .filter(open -> recovery.settledReplies().contains((String) open[1]))
                        .forEach(open -> jdbc.update(
                                "UPDATE person_data_reply_deletion SET resolved_at=clock_timestamp() WHERE id=?",
                                open[0]));
            // The restored attempt time belongs to a run that never finished. Without this, the first "not now" after
            // the administrator resumes would end the delete at once, because the 24 h cap counts from it.
            jdbc.update(
                    "UPDATE person_data_reply_deletion SET first_attempt_at=NULL WHERE request_id=? AND outcome IS NULL",
                    request);
        }
        var replies = recorded(request).values();
        if (replies.stream().allMatch(reply -> reply.removed() || reply.resolvedAt() != null)) return Gate.READY;
        if (recovery != null) return Gate.NEEDS_ADMINISTRATOR;
        return replies.stream().anyMatch(reply -> reply.outcome() == null) ? Gate.WAITING : Gate.NEEDS_ADMINISTRATOR;
    }

    /**
     * Whether an answer may be on its way to the account's Slack DM now. The send was admitted before the erasure,
     * which refuses every later one, and its end says whether Slack has the answer. Such an answer is waited for at
     * most {@link #LIMIT} after it was enqueued, and then listed as unconfirmed.
     */
    @Transactional(readOnly = true)
    public boolean sending(@Nullable Long account) {
        return account != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM agent_action WHERE subject_account_id=? AND kind='SLACK_POST'
                          AND state='EXECUTING' AND created_at+make_interval(secs=>?)>clock_timestamp())
                        """, Boolean.class, account, LIMIT.toSeconds()));
    }

    /**
     * Records unconfirmed answers that no page has shown yet, so that the gate stops for the administrator. The line
     * takes the place of its DM's earlier one, also of one that an administrator resolved: it counts other answers.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordUnconfirmed(UUID request, PersonDataSelection.RowKey line) {
        long workspace = Long.parseLong(Objects.requireNonNull(line.columns().get("workspace_id")));
        String locator = SlackReplyRows.locator(line);
        jdbc.update(
                "DELETE FROM person_data_reply_deletion WHERE request_id=? AND workspace_id=? AND locator<>?"
                        + " AND starts_with(locator,?)",
                request,
                workspace,
                locator,
                Objects.requireNonNull(SlackReplyDeletion.unconfirmedDm(locator)) + "?after=");
        jdbc.update(
                "INSERT INTO person_data_reply_deletion(id,request_id,workspace_id,locator,outcome,created_at)"
                        + " VALUES (?,?,?,?,?,clock_timestamp()) ON CONFLICT (request_id,locator) DO NOTHING",
                UUID.randomUUID(),
                request,
                workspace,
                locator,
                Outcome.NOT_CONFIRMED_GONE.name());
    }

    /**
     * Records that the request's reply gate passed: it names the digest of each frozen reply that is gone or that an
     * administrator resolved. A later recovery replays the fact, so it needs no administrator for exactly these replies
     * (#5979). The step that passes the gate calls it once, in its transaction, so the fact never outlives a rolled-back
     * pass. The person's account and identities stay in the fact for the person's export.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settled(UUID request, PersonScope person) {
        journalSettled(
                jdbc
                        .query(
                                "SELECT workspace_id,locator FROM person_data_reply_deletion WHERE request_id=?"
                                        + " AND (resolved_at IS NOT NULL OR outcome IN ('DELETED','ALREADY_GONE'))"
                                        + " ORDER BY workspace_id,locator",
                                (rs, n) -> digest(rs.getLong(1), rs.getString(2)),
                                request)
                        .stream()
                        .distinct()
                        .toList(),
                person);
    }

    /**
     * Records the copies that a store removed itself, once their step is through, so that a recovery after a restore
     * does not ask the administrator about them again (#5979).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settledRemovals(UUID request, String store, PersonScope person) {
        journalSettled(removals.settledDigests(request, store), person);
    }

    private void journalSettled(List<String> digests, PersonScope person) {
        for (int from = 0; from < digests.size(); from += DIGESTS_PER_FACT) {
            Map<String, Object> refs = new HashMap<>();
            if (person.accountId() != null) refs.put("accountId", person.accountId());
            refs.put("identities", person.identities());
            refs.put("replyDigests", digests.subList(from, Math.min(from + DIGESTS_PER_FACT, digests.size())));
            journal.record(PrivacyJournalKind.SLACK_REPLIES_SETTLED, refs);
        }
    }

    /**
     * Names one reply in a settled fact without its locator: the SHA-256 of its workspace and locator. The workspace is
     * digits, so the first line break ends it and two replies never share the hashed text.
     */
    static String digest(long workspaceId, String locator) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest((workspaceId + "\n" + locator).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("Every Java runtime provides SHA-256", impossible);
        }
    }

    /**
     * Enqueues the delete again when an earlier one is gone, for example after a workspace purge deleted it. The same
     * key returns the action that exists.
     */
    private void enqueue(UUID request, UUID reply, long workspace) {
        actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.SLACK_REPLY_DELETE,
                workspace,
                // One lane per reply: a reply that keeps answering "not now" holds back no other reply's delete, so
                // every reply's 24 h cap runs at once.
                LANE_PREFIX + request + ":" + reply,
                KEY_PREFIX + reply,
                mapper.valueToTree(new Payload(reply)),
                new ActionRequest.Options(null, MAX_ATTEMPTS, null, null, RestoreScope.NotNeeded.INSTANCE)));
    }

    /**
     * Every copy outside Hephaestus, with who acts on it. A reply that the selection froze for deletion is
     * Hephaestus's, until its delete ended without removing it and nobody resolved it. Its own store lists it, so
     * another store's entry for the same message is left out. No delete reaches unconfirmed answers, so their line is
     * the administrator's.
     */
    @Transactional(readOnly = true)
    public List<ListedCopy> listed(
            List<ExternalDelivery> deliveries, @Nullable PersonDataSelection frozen, @Nullable UUID request) {
        var replies = new LinkedHashSet<ExternalDelivery>();
        if (frozen != null)
            for (var row : frozen.rows())
                replies.add(new ExternalDelivery(
                        Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id"))),
                        Objects.requireNonNull(row.columns().get("locator"))));
        var known = request == null ? Map.<String, Reply>of() : recorded(request);
        var messages = replies.stream()
                .map(PersonDataReplyDeletions::message)
                .collect(Collectors.toUnmodifiableSet());
        var copies = new ArrayList<ListedCopy>();
        for (var copy : deliveries)
            if (!messages.contains(message(copy)))
                copies.add(new ListedCopy(copy.workspaceId(), copy.locator(), CopyHandler.ADMINISTRATOR));
        for (var reply : replies) {
            var recordedReply = known.get(reply.locator());
            CopyHandler handler;
            if (!SlackReplyDeletion.namesMessage(reply.locator())) handler = CopyHandler.ADMINISTRATOR;
            else if (recordedReply == null || recordedReply.outcome() == null || recordedReply.removed())
                handler = CopyHandler.HEPHAESTUS;
            else
                handler = recordedReply.needsAdministrator() ? CopyHandler.DELETE_FAILED : CopyHandler.ADMINISTRATOR;
            copies.add(new ListedCopy(reply.workspaceId(), reply.locator(), handler));
        }
        return copies;
    }

    /** The message that a delivery names, whichever DM its locator names. */
    private static ExternalDelivery message(ExternalDelivery delivery) {
        return new ExternalDelivery(delivery.workspaceId(), SlackReplyDeletion.messageOf(delivery.locator()));
    }

    /** The copies that need the administrator before the erasure can go on. */
    static List<ListedCopy> forAdministrator(List<ListedCopy> copies) {
        return copies.stream()
                .filter(copy -> copy.handler() != CopyHandler.HEPHAESTUS)
                .toList();
    }

    /** The request's frozen replies by locator, in the order the erasure froze them. */
    private Map<String, Reply> recorded(UUID request) {
        var replies = new LinkedHashMap<String, Reply>();
        jdbc.query(
                "SELECT workspace_id,locator,outcome,resolved_at FROM person_data_reply_deletion WHERE request_id=?"
                        + " ORDER BY created_at,id",
                (rs, n) -> {
                    String outcome = rs.getString(3);
                    Timestamp resolved = rs.getTimestamp(4);
                    var reply = new Reply(
                            rs.getLong(1),
                            Objects.requireNonNull(rs.getString(2)),
                            outcome == null ? null : Outcome.valueOf(outcome),
                            resolved == null ? null : resolved.toInstant());
                    replies.put(reply.locator(), reply);
                    return reply;
                },
                request);
        return replies;
    }

    /**
     * Whether a waiting request still has a delete that may run. The runner reads this before it takes the copy fence,
     * so a waiting request costs one query per check.
     */
    @Transactional(readOnly = true)
    public boolean stillDeleting(UUID request) {
        return removals.stillRemoving(request) || Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM person_data_request q
                  JOIN person_data_reply_deletion r ON r.request_id=q.id AND r.outcome IS NULL
                  JOIN agent_action a ON a.idempotency_key='erasure-reply:'||r.id::text AND a.ended_at IS NULL
                  WHERE q.id=? AND q.state='ERASING' AND q.waiting_for='SLACK_REPLY_DELETION')
                """, Boolean.class, request));
    }

    /** Sets the waiting request's next check. */
    @Transactional
    public void postpone(UUID request) {
        jdbc.update(
                "UPDATE person_data_request SET next_check_at=clock_timestamp()+make_interval(secs=>?),"
                        + "version=version+1 WHERE id=? AND state='ERASING'",
                CHECK_AGAIN.toSeconds(),
                request);
    }

    /** Resolves every reply that Hephaestus could not delete and that the administrator was shown. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolve(UUID request) {
        resolveFailedDeletes(request);
        removals.resolve(request);
    }

    /** Resolves only the replies, for a replayed resolution: see {@link PersonDataService#requestErasureInRecovery}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolveReplies(UUID request) {
        resolveFailedDeletes(request);
    }

    private void resolveFailedDeletes(UUID request) {
        jdbc.update(
                "UPDATE person_data_reply_deletion SET resolved_at=clock_timestamp() WHERE request_id=?"
                        + " AND resolved_at IS NULL AND outcome IS NOT NULL AND outcome NOT IN ('DELETED','ALREADY_GONE')",
                request);
    }

    /** Drops the record with the request's completion; the receipt keeps no locator. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forget(UUID request) {
        jdbc.update("DELETE FROM person_data_reply_deletion WHERE request_id=?", request);
        removals.forget(request);
    }

    /** What the erasure step of a store that removes copies itself does on this pass ({@link PersonDataExternalRemovals}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public Gate removalGate(UUID request, String store, List<ExternalRemoval> removed, @Nullable Evidence recovery) {
        return removals.gate(request, store, removed, recovery);
    }

    /** Records a store's removals on the request right after its preparation ({@link PersonDataExternalRemovals}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordRemovals(UUID request, String store, List<ExternalRemoval> removed) {
        removals.record(request, store, removed);
    }

    /** Whether a removal of the store may still run now, so its wait checks again soon. */
    @Transactional(readOnly = true)
    public boolean removing(UUID request, String store) {
        return removals.removing(request, store);
    }

    /** Takes the removals' current outcomes where the request is locked, for example on the administrator's resume. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleRemovals(UUID request, List<ExternalRemoval> removed) {
        removals.settle(request, removed);
    }

    /** The copies that the request's stores removed themselves, with who acts on each. */
    @Transactional(readOnly = true)
    public List<ListedCopy> listedRemovals(UUID request, Map<UUID, ExternalRemoval> live) {
        return removals.listed(request, live);
    }

    /**
     * Starts an attempt of the delete: records the first attempt's database time once, and returns the reply. Empty when
     * the request completed or the delete already has an outcome.
     */
    @Transactional
    public Optional<Attempt> begin(UUID reply) {
        List<Attempt> started = jdbc.query(
                """
                UPDATE person_data_reply_deletion SET first_attempt_at=COALESCE(first_attempt_at,clock_timestamp())
                WHERE id=? AND outcome IS NULL
                RETURNING workspace_id,locator,first_attempt_at,clock_timestamp()
                """,
                (rs, n) -> new Attempt(
                        rs.getLong(1),
                        Objects.requireNonNull(rs.getString(2)),
                        rs.getTimestamp(3).toInstant().plus(LIMIT),
                        rs.getTimestamp(4).toInstant()),
                reply);
        return started.stream().findFirst();
    }

    /** Records the latest "not now" code of a delete that may still run. */
    @Transactional
    public void note(UUID reply, String code) {
        jdbc.update("UPDATE person_data_reply_deletion SET last_code=? WHERE id=? AND outcome IS NULL", code, reply);
    }

    /** Records what the delete came to, once. */
    @Transactional
    public void settle(UUID reply, Outcome outcome, @Nullable String code) {
        jdbc.update(
                "UPDATE person_data_reply_deletion SET outcome=?,last_code=COALESCE(?,last_code) WHERE id=?"
                        + " AND outcome IS NULL",
                outcome.name(),
                code,
                reply);
    }

    /**
     * Gives an outcome to a delete whose action ended without one, in the transaction that ended it: the reaper, the
     * outbox's own attempt cap, or an exception after the write started.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(UUID reply, Outcome outcome) {
        jdbc.update(
                "UPDATE person_data_reply_deletion SET outcome=? WHERE id=? AND outcome IS NULL",
                outcome.name(),
                reply);
    }
}
