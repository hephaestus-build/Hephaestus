package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyOutcome;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRecord;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The replies that a person's erasure deletes in Slack (#5447), kept on the request: which ones its admission froze, what
 * each delete came to, and which ones an administrator resolved. The erasure reads this record, never the live rows
 * that named a reply, so a disconnect, a retention or a source erasure during the wait changes nothing it decides.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonDataReplyDeletions implements ErasureReplyRecord {
    /** How long a waiting request rests between two cheap checks of its deletes. */
    static final Duration CHECK_AGAIN = Duration.ofSeconds(30);
    /**
     * The erasure's cap on one Slack removal, from the time when the erasure asks for it: no delete of a reply starts
     * later, and the wait for a mentor post's removal ends then ({@link PersonDataExternalRemovals}).
     */
    static final Duration LIMIT = Duration.ofHours(24);

    private final JdbcTemplate jdbc;
    private final ErasureReplyRemovals slack;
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
            @Nullable ErasureReplyOutcome outcome,
            @Nullable Instant resolvedAt) {
        boolean removed() {
            return outcome != null && outcome.removed();
        }

        /** The delete ended, the reply may still be in Slack, and nobody has resolved it yet. */
        boolean needsAdministrator() {
            return outcome != null && !outcome.removed() && resolvedAt == null;
        }
    }

    /** Records the frozen replies before {@link #remove} asks for their removal. */
    @Transactional
    public void record(UUID request, PersonDataSelection frozen) {
        recordFrozen(request, frozen);
    }

    /**
     * Asks for the removal of each recorded reply without an outcome, and records how the ended removals came out. It
     * waits for an attempt that is ending, so it runs before the erasure step, without a lock on the account or the
     * request. A pass that breaks off leaves the removals, and a later one finds them.
     */
    @Transactional
    public void remove(UUID request) {
        var open = new TreeMap<Long, List<ErasureReplyRemovals.Reply>>();
        jdbc.query(
                "SELECT workspace_id,id,locator,created_at FROM person_data_reply_deletion WHERE request_id=?"
                        + " AND outcome IS NULL ORDER BY created_at,id",
                rs -> {
                    open.computeIfAbsent(rs.getLong(1), _ -> new ArrayList<>())
                            .add(new ErasureReplyRemovals.Reply(
                                    Objects.requireNonNull(rs.getObject(2, UUID.class)),
                                    Objects.requireNonNull(rs.getString(3)),
                                    rs.getTimestamp(4).toInstant()));
                },
                request);
        var deleted = new LinkedHashSet<ExternalDelivery>();
        open.forEach((workspace, replies) -> {
            var outcomes = slack.remove(workspace, replies, LIMIT);
            for (var reply : replies) {
                var outcome = outcomes.get(reply.id());
                if (outcome == null) continue;
                if (outcome == ErasureReplyOutcome.DELETED)
                    deleted.add(message(new ExternalDelivery(workspace, reply.locator())));
                jdbc.update(
                        "UPDATE person_data_reply_deletion SET outcome=? WHERE id=? AND outcome IS NULL",
                        outcome.name(),
                        reply.id());
            }
        });
        // A reply with no recorded DM can have two locators. Only a confirmed delete answers an earlier miss.
        if (deleted.isEmpty()) return;
        for (var earlier : recorded(request).values()) {
            if (earlier.outcome() != ErasureReplyOutcome.NOT_CONFIRMED_GONE
                    || !earlier.locator().endsWith(SlackReplyDeletion.DM_UNRECORDED)
                    || !deleted.contains(message(new ExternalDelivery(earlier.workspaceId(), earlier.locator()))))
                continue;
            jdbc.update(
                    "UPDATE person_data_reply_deletion SET outcome='DELETED' WHERE request_id=? AND workspace_id=?"
                            + " AND locator=? AND outcome='NOT_CONFIRMED_GONE'",
                    request,
                    earlier.workspaceId(),
                    earlier.locator());
        }
    }

    private void recordFrozen(UUID request, PersonDataSelection frozen) {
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
    }

    /**
     * Records the frozen replies and says what the erasure step does. Runs under the request lock in the step's
     * transaction. A reply that the step found only now has no removal yet, so the next pass asks for it. A recovery run
     * ({@code recovery} not null) never waits, because no outbox runs during it: a reply that is not gone needs the
     * replayed facts' evidence.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Gate gate(UUID request, PersonDataSelection frozen, @Nullable Evidence recovery) {
        recordFrozen(request, frozen);
        if (recovery != null) {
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
            // A restored removal belongs to a run that never finished, and its last time may have passed. Without this,
            // its end would answer the pass that follows the administrator's Resume.
            jdbc.update(
                    "UPDATE person_data_reply_deletion SET created_at=clock_timestamp() WHERE request_id=?"
                            + " AND outcome IS NULL",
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
        return account != null
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM agent_action WHERE subject_account_id=? AND kind='SLACK_POST'
                          AND wanted='PRESENT' AND state='EXECUTING' AND created_at+make_interval(secs=>?)>clock_timestamp())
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
                ErasureReplyOutcome.NOT_CONFIRMED_GONE.name());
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
        var messages = replies.stream().map(PersonDataReplyDeletions::message).collect(Collectors.toUnmodifiableSet());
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
            else handler = recordedReply.needsAdministrator() ? CopyHandler.DELETE_FAILED : CopyHandler.ADMINISTRATOR;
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
                            outcome == null ? null : ErasureReplyOutcome.valueOf(outcome),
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
                  JOIN agent_action a ON a.ended_at IS NULL
                    AND a.idempotency_key='slack_reply:'||substring(r.locator from 'question=([0-9a-f-]{36})')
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

    @Override
    @Transactional
    public void note(long workspaceId, UUID question, String code) {
        jdbc.update(
                "UPDATE person_data_reply_deletion SET last_code=? WHERE workspace_id=? AND outcome IS NULL"
                        + " AND strpos(locator,?)>0",
                code,
                workspaceId,
                "question=" + question);
    }
}
