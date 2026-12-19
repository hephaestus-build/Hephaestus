package de.tum.cit.aet.hephaestus.reviews.practices.review.report;

import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewDifference;
import de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ProblemChangesDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.RemovalGuardDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanPracticeReportDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Comparison;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWithholdings;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

public record FrozenScanReport(
        int schemaVersion,
        boolean listingComplete,
        @Nullable UUID baselineScanId,
        Comparison comparison,
        ScanCountsDTO recordedCounts,
        ProblemChangesDTO problemChanges,
        List<ScanPracticeReportDTO> practices,
        List<ReasonCountDTO> withheldReasons,
        List<ReasonCountDTO> notReviewedReasons,
        RemovalGuardDTO removalGuard,
        boolean expired,
        int expiredProofPairs,
        int redactedProofPairs) {
    /** A practice's comparison with the baseline that says its standard or its method changed, or that it is new. */
    private static final Set<Comparison> STANDARD_CHANGES =
            EnumSet.of(Comparison.FIRST_SCAN, Comparison.STANDARD_CHANGED, Comparison.METHOD_CHANGED);

    public FrozenScanReport {
        practices = List.copyOf(practices);
        withheldReasons = shownToStaff(withheldReasons);
        notReviewedReasons = shownToStaff(notReviewedReasons);
    }

    /** The counts as staff read them: one row for each reason that {@link ReviewWithholdings#shownToStaff} gives. */
    private static List<ReasonCountDTO> shownToStaff(List<ReasonCountDTO> stored) {
        var counts = new TreeMap<String, Integer>();
        for (var row : stored) {
            var reason = Objects.requireNonNull(ReviewWithholdings.shownToStaff(row.reason()));
            counts.merge(reason, row.count(), Math::addExact);
        }
        return counts.entrySet().stream()
                .map(row -> new ReasonCountDTO(
                        row.getKey(), row.getKey().replace('_', ' ').toLowerCase(Locale.ROOT), row.getValue()))
                .toList();
    }

    /**
     * How this report's scan differs from {@code baseline}, the report of the review that {@link #baselineScanId}
     * names (ADR 0167 decision 6). The setup changed when the practices differ, or when a practice's selector, review
     * digest or method differs, as {@code ProblemComparison.comparability} recorded it for each practice at the
     * freeze. Nothing pins evidence from outside the commit yet, so the evidence is unknown.
     */
    public ReviewChangeDTO changeSince(UUID baselineId, boolean sameVersion, FrozenScanReport baseline) {
        boolean sameSetup = practiceIds().equals(baseline.practiceIds())
                && practices.stream().noneMatch(p -> STANDARD_CHANGES.contains(p.comparison()));
        return new ReviewChangeDTO(
                baselineId,
                sameVersion ? ReviewDifference.SAME : ReviewDifference.CHANGED,
                ReviewDifference.UNKNOWN,
                sameSetup ? ReviewDifference.SAME : ReviewDifference.CHANGED);
    }

    private Set<String> practiceIds() {
        return practices.stream().map(ScanPracticeReportDTO::practiceId).collect(Collectors.toUnmodifiableSet());
    }
}
