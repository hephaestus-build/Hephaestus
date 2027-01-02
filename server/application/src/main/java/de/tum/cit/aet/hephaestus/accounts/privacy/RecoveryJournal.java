package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.FailureReason;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** What the restored journal says about a manifest's facts, and the record of the facts that recovery replayed. */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecoveryJournal {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final PrivacyJournalShipping shipping;
    private final ObjectMapper mapper;
    private final OrganizationJobs organizations;
    private final OrganizationErasure erasure;

    /** Check all owners and identities before any erasure. Even a backup with the receipt can still hold the organization. */
    @SuppressWarnings("PMD.PreserveStackTrace") // A refusal has no cause, because its text can quote an identity.
    void replay(RecoveryManifest manifest, BiFunction<OrganizationContext, List<Replay>, Runnable> prepare) {
        var hosts = organizations.all();
        var restored = hosts.stream().map(OrganizationContext::id).collect(Collectors.toSet());
        var erased = manifest.facts().entrySet().stream()
                .filter(entry -> entry.getValue().stream()
                        .anyMatch(fact -> fact.kind() == PrivacyJournalKind.ORGANIZATION_ERASED))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        if (hosts.isEmpty() || hosts.stream().anyMatch(host -> host.first() && erased.contains(host.id())))
            throw new RecoveryManifest.Refused(FailureReason.MANIFEST_INVALID);
        for (long owner : manifest.facts().keySet()) {
            if (!restored.contains(owner) && !erased.contains(owner))
                throw new RecoveryManifest.Refused(FailureReason.ORGANIZATION_MISSING, owner);
        }
        List<Runnable> plans = new ArrayList<>();
        for (var host : hosts) {
            if (erased.contains(host.id())) continue;
            var facts = manifest.facts().getOrDefault(host.id(), List.of());
            var plan = host.bind()
                    .call(() -> Objects.requireNonNull(transactions.execute(status -> prepare.apply(host, facts))));
            plans.add(() -> host.bind().run(plan));
        }
        try {
            reserveIds(manifest, hosts);
        } catch (RuntimeException failure) {
            throw new RecoveryManifest.Refused(FailureReason.ID_SEQUENCES);
        }
        for (var host : hosts) {
            if (erased.contains(host.id())) host.bind().run(erasure::restore);
        }
        plans.forEach(Runnable::run);
    }

    /**
     * A fact replays unless the restored journal holds it, or journal retention pruned it before the restored
     * database's backup: then the restored database already holds its effect.
     */
    List<Replay> unapplied(List<Replay> declared) {
        if (declared.isEmpty()) return List.of();
        Set<UUID> restored = Objects.requireNonNull(transactions.execute(status -> Set.copyOf(jdbc.queryForList(
                "SELECT entry_id FROM privacy_journal WHERE entry_id = ANY(?)",
                UUID.class,
                new SqlArrayValue("uuid", declared.stream().map(Replay::entryId).toArray())))));
        List<@Nullable Timestamp> floor = jdbc.queryForList(
                "SELECT pruned_before FROM privacy_journal_prune_floor WHERE id = 1", Timestamp.class);
        @Nullable Timestamp boundary = floor.isEmpty() ? null : floor.getFirst();
        @Nullable Instant prunedBefore = boundary == null ? null : boundary.toInstant();
        return RecoveryOrder.sorted(declared.stream()
                .filter(replay -> !restored.contains(replay.entryId()))
                .filter(replay -> {
                    Instant recordedAt = replay.recordedAt();
                    return prunedBefore == null || recordedAt == null || !recordedAt.isBefore(prunedBefore);
                })
                .toList());
    }

    /**
     * The IDs that recovery leaves unused above the highest recorded ID of each sequence. The journal marks each
     * sequence when it writes a fact, so an ID that the sequence gave out before a manifest's last fact is at or below a
     * mark. An ID given out after that fact, or after the backup when no fact followed it, has no mark. The margin keeps
     * the next IDs free for those. A sequence also gives out an ID for an insert that writes no row, such as an
     * {@code ON CONFLICT} upsert of a known item. More sequence values than the margin after the last fact can repeat an
     * ID of a row from that time, but no fact names it. Each column is a bigint, so the IDs that the margin skips cost
     * nothing.
     */
    static final long ID_MARGIN = 1_000;

    /**
     * Moves each ID sequence that a fact can name past every ID that the journal recorded: the IDs that the facts name
     * and the marks that the journal wrote with them. The restore undid those rows, but the journal still holds their
     * IDs, so a new row must never take one. Each sequence moves to the highest of these IDs, its restored value and
     * the highest ID of its tables, plus {@link #ID_MARGIN}. It only moves forward. A restart moves it once more by the
     * margin, which skips IDs and repeats none.
     */
    private void reserveIds(RecoveryManifest manifest, List<OrganizationContext> hosts) {
        Map<JournalIdSequence, Long> highest = new EnumMap<>(JournalIdSequence.class);
        highest.putAll(manifest.idMarks());
        for (var facts : manifest.facts().values()) {
            for (var replay : facts) {
                JournalIdSequence.named(replay.refs(), (sequence, id) -> highest.merge(sequence, id, Math::max));
            }
        }
        // The sequences are shared. A fixed ID restored into a table can exceed the last sequence value.
        for (var host : hosts)
            host.bind().run(() -> {
                var workspaces = Objects.requireNonNull(transactions.execute(status -> {
                    JournalIdSequence.includeRows(jdbc, highest, false);
                    return organizations.workspaces();
                }));
                for (long workspace : workspaces) {
                    OrganizationJobs.workspace(workspace)
                            .run(() -> transactions.executeWithoutResult(
                                    status -> JournalIdSequence.includeRows(jdbc, highest, true)));
                }
            });
        transactions.executeWithoutResult(status -> {
            for (var sequence : JournalIdSequence.values()) {
                jdbc.queryForObject(
                        "SELECT setval('%1$s', GREATEST(?, (SELECT last_value FROM %1$s)) + ?)"
                                .formatted(sequence.sequence()),
                        Long.class,
                        highest.getOrDefault(sequence, 0L),
                        ID_MARGIN);
            }
        });
    }

    /**
     * The replay record: each replayed fact becomes a journal row with its own entry ID. A restore of a later backup
     * finds it and does not replay the fact again, also after a new account or workspace took the same ID. A restart
     * before this commit replays every fact again, which is safe because each step is idempotent.
     *
     * <p>The row counts as shipped. A fact with its original entry ID already has its object, and a second write
     * under that key with other bytes would fail forever. A hand fact needs only the backups that hold this row.
     *
     * <p>The same transaction records the restore in {@code database_restore}: {@code restored_at} is now, and
     * {@code restore_point} is the manifest's. {@code restored_at} has millisecond precision: a browser reads it as a
     * {@code Date} and sends it back to dismiss the notice, and a finer value would never match. Each client drops its
     * cached data when it reads a new {@code restored_at}. A run that finds the same recovery point already recorded,
     * such as a start after completion, changes nothing. A run that fails before this commit records nothing.
     */
    void recordReplayed(List<Replay> replays, Instant restorePoint) {
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO database_restore(id, restored_at, restore_point)
                    VALUES (1, date_trunc('milliseconds', clock_timestamp()), ?)
                    ON CONFLICT (id) DO UPDATE
                    SET restored_at = date_trunc('milliseconds', clock_timestamp()),
                        restore_point = EXCLUDED.restore_point
                    WHERE database_restore.restore_point <> EXCLUDED.restore_point
                    """, Timestamp.from(restorePoint));
            for (var replay : replays) {
                Instant recordedAt = replay.recordedAt();
                jdbc.update(
                        """
                        INSERT INTO privacy_journal(entry_id, kind, refs, id_marks, recorded_at, requires_shipping, shipped_at)
                        VALUES (?, ?, CAST(? AS jsonb), CAST(? AS jsonb), COALESCE(?, clock_timestamp()), ?, clock_timestamp())
                        ON CONFLICT (entry_id) DO NOTHING
                        """,
                        replay.entryId(),
                        replay.kind().name(),
                        mapper.writeValueAsString(new TreeMap<>(replay.refs())),
                        replay.idMarks() == null ? null : mapper.writeValueAsString(replay.idMarks()),
                        recordedAt == null ? null : Timestamp.from(recordedAt),
                        shipping.enabled());
            }
        });
    }
}
