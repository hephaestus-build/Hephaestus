package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ResearchSubjectReference;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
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

    /**
     * A fact replays unless the restored journal holds it, or journal retention pruned it before the restored
     * database's backup: then the restored database already holds its effect.
     */
    List<Replay> unapplied(List<Replay> declared) {
        if (declared.isEmpty()) return List.of();
        Set<UUID> restored = Set.copyOf(jdbc.queryForList(
                "SELECT entry_id FROM privacy_journal WHERE entry_id = ANY(?)",
                UUID.class,
                new SqlArrayValue("uuid", declared.stream().map(Replay::entryId).toArray())));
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
     * Moves the account ID sequence past every account that a fact names. The restore undid those accounts, but the
     * privacy journal still names their IDs, so a new account must never take one. The sequence only moves forward.
     */
    void reserveAccountIds(List<Replay> declared) {
        long highest = declared.stream()
                .flatMap(replay -> accountIds(replay.refs()))
                .mapToLong(Long::longValue)
                .max()
                .orElse(0);
        if (highest == 0) return;
        jdbc.queryForObject(
                "SELECT setval('public.account_id_seq', GREATEST(?, (SELECT last_value FROM public.account_id_seq)))",
                Long.class,
                highest);
    }

    /** The accounts that a fact's references name: its own account, and the subjects of a research release. */
    private static Stream<Long> accountIds(Map<String, Object> refs) {
        Stream<?> links = refs.get("subjectLinks") instanceof List<?> list ? list.stream() : Stream.empty();
        return Stream.concat(
                Stream.ofNullable(refs.get("accountId"))
                        .filter(Long.class::isInstance)
                        .map(Long.class::cast),
                links.<Long>mapMulti((link, accounts) -> {
                    if (link instanceof ResearchSubjectReference subject) accounts.accept(subject.accountId());
                }));
    }

    /**
     * The replay record: each replayed fact becomes a journal row with its own entry ID. A restore of a later backup
     * finds it and does not replay the fact again, also after a new account or workspace took the same ID. A restart
     * before this commit replays every fact again, which is safe because each step is idempotent.
     *
     * <p>The row counts as shipped. A fact with its original entry ID already has its object, and a second write
     * under that key with other bytes would fail forever. A hand fact needs only the backups that hold this row.
     *
     * <p>The same transaction records the restore on the instance: {@code restored_at} is now, and
     * {@code restore_point} is the manifest's. {@code restored_at} has millisecond precision: a browser reads it as a
     * {@code Date} and sends it back to dismiss the notice, and a finer value would never match. Each client drops its
     * cached data when it reads a new {@code restored_at}. A run that finds the same recovery point already recorded,
     * such as a start after completion, changes nothing. A run that fails before this commit records nothing.
     */
    void recordReplayed(List<Replay> replays, Instant restorePoint) {
        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO instance_settings(id, restored_at, restore_point)
                    VALUES (1, date_trunc('milliseconds', clock_timestamp()), ?)
                    ON CONFLICT (id) DO UPDATE
                    SET restored_at = date_trunc('milliseconds', clock_timestamp()),
                        restore_point = EXCLUDED.restore_point,
                        version = instance_settings.version + 1
                    WHERE instance_settings.restore_point IS DISTINCT FROM EXCLUDED.restore_point
                    """, Timestamp.from(restorePoint));
            for (var replay : replays) {
                Instant recordedAt = replay.recordedAt();
                jdbc.update(
                        """
                        INSERT INTO privacy_journal(entry_id, kind, refs, recorded_at, requires_shipping, shipped_at)
                        VALUES (?, ?, CAST(? AS jsonb), COALESCE(?, clock_timestamp()), ?, clock_timestamp())
                        ON CONFLICT (entry_id) DO NOTHING
                        """,
                        replay.entryId(),
                        replay.kind().name(),
                        mapper.writeValueAsString(new TreeMap<>(replay.refs())),
                        recordedAt == null ? null : Timestamp.from(recordedAt),
                        shipping.enabled());
            }
        });
    }
}
