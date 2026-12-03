package de.tum.cit.aet.hephaestus.mentor.contact;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The unprompted notices that a person already had, which {@code MentorEffects.unprompted} writes with the send intent.
 * A notice counts from its commit unless its transport refused it or it expired, so a notice in flight holds the next
 * one too, and so does an unconfirmed one: its write started, so the person may have it. Each read is one statement,
 * so its count and its last notice come from the same snapshot.
 */
@WorkspaceAgnostic(
        "ADR 0139 rule 4 caps a person's unprompted notices across all workspaces; the account and row-level security"
                + " bound it")
interface MentorNoticeRepository extends Repository<MentorEffect, UUID> {
    String NOTICES = """
            SELECT new de.tum.cit.aet.hephaestus.mentor.contact.MentorNoticeRepository$Notices(
                count(CASE WHEN e.createdAt >= :dayStart THEN e.id END), max(e.createdAt))
            FROM MentorEffect e
            WHERE e.accountId = :account
                AND e.ownerKind = de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind.PERSONAL
                AND e.kind = de.tum.cit.aet.hephaestus.mentor.spi.EffectKind.UNPROMPTED_NOTICE
                AND (e.outcome IS NULL OR e.outcome NOT IN (
                    de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect.Outcome.REFUSED,
                    de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect.Outcome.EXPIRED))
                AND e.createdAt >= :from
            """;

    /**
     * Before a notice is written: every notice since {@code from}, with no upper end, so a notice that another
     * transaction commits after the caller's evaluation time still counts.
     */
    @Query(NOTICES)
    Notices since(@Param("account") long account, @Param("dayStart") Instant dayStart, @Param("from") Instant from);

    /**
     * At the send of {@code notice}: the notices committed before it. A notice committed after it saw it at its own
     * commit, so that one yields, not this one.
     */
    @Query(NOTICES + """
                AND e.createdAt < (SELECT s.createdAt FROM MentorEffect s WHERE s.accountId = :account AND s.id = :notice)
            """)
    Notices before(
            @Param("account") long account,
            @Param("dayStart") Instant dayStart,
            @Param("from") Instant from,
            @Param("notice") UUID notice);

    /** How many notices fall on the local date from {@code dayStart}, and the last one since the read's start. */
    record Notices(Long today, @Nullable Instant last) {}
}
