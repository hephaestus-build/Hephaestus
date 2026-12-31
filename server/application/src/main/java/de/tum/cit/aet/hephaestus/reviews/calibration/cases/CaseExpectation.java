package de.tum.cit.aet.hephaestus.reviews.calibration.cases;

import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * What one practice must find on one test case, and why. It belongs to the workspace. Each write raises
 * {@code revision}, and a write names the revision that it read.
 */
@Entity
@Table(
        name = "case_expectation",
        // The database also treats two absent contributions as equal (NULLS NOT DISTINCT).
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_case_expectation_about",
                        columnNames = {"workspace_id", "case_id", "practice_id", "about_account_id", "about_role"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class CaseExpectation {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "case_id", nullable = false)
    private UUID caseId;

    @Column(name = "practice_id", nullable = false)
    private long practiceId;

    /** With {@link #aboutRole}: the contribution that the expectation is about. Both absent: the work. */
    @Column(name = "about_account_id")
    private @Nullable Long aboutAccountId;

    @Column(name = "about_role", length = 64)
    private @Nullable String aboutRole;

    /** The practice version whose criteria the admin read. */
    @Column(name = "decided_at_version_id", nullable = false)
    private long decidedAtVersionId;

    /** Absent while nobody decided. */
    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable ResultOutcome expected;

    @Column(nullable = false, length = 4000)
    private String why;

    @Column(name = "proven_by", nullable = false, length = 16)
    private String provenBy;

    @Column(length = 16)
    private @Nullable String wrong;

    @Column(nullable = false)
    private long revision;

    @Column(name = "changed_by")
    private @Nullable Long changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;
}
