package de.tum.cit.aet.hephaestus.reviews.review.report;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDifference;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ProblemChangesDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.RemovalGuardDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanPracticeReportDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Comparison;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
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
     * names (ADR 0167 decision 6). The setup changed when the practices differ, when a practice's selector, meaning
     * key or method differs, as {@code ProblemComparison.comparability} recorded it for each practice at the freeze, or
     * when another version has a different check. Compare the versions' current review digests on the same basis.
     * A corrected check with the same meaning still compares its problems.
     */
    public ReviewChangeDTO changeSince(
            UUID baselineId, boolean sameVersion, FrozenScanReport baseline, Map<String, String> currentDigests) {
        var earlier = baseline.practices.stream()
                .collect(Collectors.toUnmodifiableMap(ScanPracticeReportDTO::practiceId, Function.identity()));
        boolean sameSetup = practiceIds().equals(baseline.practiceIds())
                && practices.stream()
                        .noneMatch(p -> STANDARD_CHANGES.contains(p.comparison())
                                || corrected(Objects.requireNonNull(earlier.get(p.practiceId())), p, currentDigests));
        return new ReviewChangeDTO(
                baselineId,
                sameVersion ? ReviewDifference.SAME : ReviewDifference.CHANGED,
                sameSetup ? ReviewDifference.SAME : ReviewDifference.CHANGED);
    }

    /**
     * An upgrade can change how a digest is calculated. Use the recorded digest only for a version that is gone.
     * Two reports of the same version always refer to the same check.
     */
    private static boolean corrected(
            ScanPracticeReportDTO before, ScanPracticeReportDTO after, Map<String, String> currentDigests) {
        return !before.practiceVersionId().equals(after.practiceVersionId())
                && !currentDigests
                        .getOrDefault(before.practiceVersionId(), before.reviewDigest())
                        .equals(currentDigests.getOrDefault(after.practiceVersionId(), after.reviewDigest()));
    }

    private Set<String> practiceIds() {
        return practices.stream().map(ScanPracticeReportDTO::practiceId).collect(Collectors.toUnmodifiableSet());
    }
}
