package de.tum.cit.aet.hephaestus.mentor.contact;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The unprompted notices that hold a person's daily budget, which {@code MentorEffects.unprompted} writes with the send
 * intent. A notification happens at its send, not at its commit. The store keeps no send time, so a notice counts by
 * its settlement, the first stored fact at or after its send:
 *
 * <ul>
 *   <li>a notice that still waits to send holds a slot on every date until it settles, also one committed the day
 *       before and held by quiet hours;
 *   <li>a delivered notice counts on the local date it settled, and so does an unconfirmed one, whose delivery could
 *       not be ruled out. A post that settles after midnight counts on the later date, never on neither;
 *   <li>a refused or expired notice never notified, so it counts nowhere.
 * </ul>
 *
 * Each read is one statement, so its count, its last notice and, at a send, whether the named notice still waits come
 * from the same snapshot.
 */
@WorkspaceAgnostic(
        "ADR 0139 rule 4 caps a person's unprompted notices across all workspaces; the account and row-level security"
                + " bound it")
interface MentorNoticeRepository extends Repository<MentorEffect, UUID> {
    String NOTICES = """
            FROM MentorEffect e
            WHERE e.accountId = :account
                AND e.ownerKind = de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind.PERSONAL
                AND e.kind = de.tum.cit.aet.hephaestus.mentor.spi.EffectKind.UNPROMPTED_NOTICE
                AND (e.outcome IS NULL OR (e.settledAt >= :from AND e.outcome IN (
                    de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect.Outcome.DELIVERED,
                    de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect.Outcome.UNCONFIRMED)))
            """;

    /**
     * Before a notice is written: how many notices hold a slot on the date from {@code dayStart}, and the last notice
     * that the spacing measures from.
     */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentor.contact.MentorNoticeRepository$Notices(
                count(CASE WHEN e.outcome IS NULL OR e.settledAt >= :dayStart THEN e.id END),
                max(coalesce(e.settledAt, e.createdAt)),
                0L)
            """ + NOTICES)
    Notices before(@Param("account") long account, @Param("dayStart") Instant dayStart, @Param("from") Instant from);

    /** At the send of {@code notice}: every other notice that holds a slot, and whether this one still waits to send. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentor.contact.MentorNoticeRepository$Notices(
                count(CASE WHEN e.id <> :notice AND (e.outcome IS NULL OR e.settledAt >= :dayStart) THEN e.id END),
                max(CASE WHEN e.id <> :notice THEN coalesce(e.settledAt, e.createdAt) END),
                count(CASE WHEN e.id = :notice AND e.outcome IS NULL THEN e.id END))
            """ + NOTICES)
    Notices besides(
            @Param("account") long account,
            @Param("dayStart") Instant dayStart,
            @Param("from") Instant from,
            @Param("notice") UUID notice);

    /**
     * How many notices hold a slot on the date; the last notice, which is the latest delivered or unconfirmed settlement
     * since the read's start or the creation of a waiting notice, however old; and whether the notice that a send names
     * still waits to send ({@code 1}) or not ({@code 0}).
     */
    record Notices(Long today, @Nullable Instant last, Long sending) {}
}
