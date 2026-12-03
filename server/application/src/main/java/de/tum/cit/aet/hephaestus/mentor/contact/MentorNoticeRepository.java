package de.tum.cit.aet.hephaestus.mentor.contact;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The unprompted notices that a person already had, which B3's commit writes with the send intent. A notice counts from
 * its commit unless its transport refused it or it expired, so a notice in flight holds the next one too, and so does an
 * unconfirmed one: its write started, so the person may have it. The window has no upper end: a notice that another
 * transaction commits after the caller's evaluation time still counts.
 */
@WorkspaceAgnostic(
        "ADR 0139 rule 4 caps a person's unprompted notices across all workspaces; the account and row-level security"
                + " bound it")
interface MentorNoticeRepository extends Repository<MentorEffect, UUID> {
    @Query("""
            SELECT count(e) FROM MentorEffect e
            WHERE e.accountId = :account
                AND e.ownerKind = de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind.PERSONAL
                AND e.kind = de.tum.cit.aet.hephaestus.mentor.spi.EffectKind.UNPROMPTED_NOTICE
                AND (e.outcome IS NULL OR e.outcome NOT IN (
                    de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect.Outcome.REFUSED,
                    de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect.Outcome.EXPIRED))
                AND e.createdAt >= :from
            """)
    long countSince(@Param("account") long account, @Param("from") Instant from);

    @Query("""
            SELECT max(e.createdAt) FROM MentorEffect e
            WHERE e.accountId = :account
                AND e.ownerKind = de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind.PERSONAL
                AND e.kind = de.tum.cit.aet.hephaestus.mentor.spi.EffectKind.UNPROMPTED_NOTICE
                AND (e.outcome IS NULL OR e.outcome NOT IN (
                    de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect.Outcome.REFUSED,
                    de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffect.Outcome.EXPIRED))
                AND e.createdAt >= :from
            """)
    Optional<Instant> lastSince(@Param("account") long account, @Param("from") Instant from);
}
