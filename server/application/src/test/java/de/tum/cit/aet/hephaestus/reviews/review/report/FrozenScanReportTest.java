package de.tum.cit.aet.hephaestus.reviews.review.report;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDifference;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewMethodDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ProblemChangesDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.RemovalGuardDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanPracticeReportDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Comparison;
import de.tum.cit.aet.hephaestus.reviews.spi.RemovalGuardState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

class FrozenScanReportTest extends BaseUnitTest {
    private final JsonMapper json = new JsonMapper();

    @Test
    void countsAPersonsChoiceWithTheRolesThatNobodyHolds() {
        var report = report(
                new ReasonCountDTO("CONSENT_WITHHELD", "consent withheld", 2),
                new ReasonCountDTO("ROLE_UNAVAILABLE", "role unavailable", 3),
                new ReasonCountDTO("VERSION_UNAVAILABLE", "version unavailable", 1));

        assertThat(report.withheldReasons())
                .containsExactly(
                        new ReasonCountDTO("ROLE_UNAVAILABLE", "role unavailable", 5),
                        new ReasonCountDTO("VERSION_UNAVAILABLE", "version unavailable", 1));
        assertThat(report.notReviewedReasons()).isEqualTo(report.withheldReasons());
    }

    @Test
    void readsAStoredReportTheSameWay() {
        var stored = json.writeValueAsString(report(new ReasonCountDTO("ROLE_UNAVAILABLE", "role unavailable", 2)))
                .replace("ROLE_UNAVAILABLE", "CONSENT_WITHHELD")
                .replace("role unavailable", "consent withheld");

        assertThat(json.readValue(stored, FrozenScanReport.class))
                .isEqualTo(report(new ReasonCountDTO("ROLE_UNAVAILABLE", "role unavailable", 2)));
    }

    @ParameterizedTest(name = "from version {0} with {1} to 2 with v7:two, {2}")
    @CsvSource({
        "1, v7:two, COMPARABLE, SAME",
        "1, v7:one, COMPARABLE, CHANGED",
        "1, v7:two, STANDARD_CHANGED, CHANGED",
        // An upgrade gave the digest of this version another form.
        "2, v6:two, COMPARABLE, SAME"
    })
    void shouldSayThatTheSetupChangedWhenACheckWasCorrected(
            String version, String digest, Comparison comparison, ReviewDifference expected) {
        var baseline = report(List.of(practice(version, digest, Comparison.FIRST_SCAN)));
        var report = report(List.of(practice("2", "v7:two", comparison)));

        assertThat(report.changeSince(UUID.randomUUID(), true, baseline, Map.of())
                        .setup())
                .isEqualTo(expected);
    }

    @Test
    void shouldKeepTheSetupAfterAGuidanceEditAcrossADigestUpgrade() {
        var baseline = report(List.of(practice("1", "v6:old", Comparison.FIRST_SCAN)));
        var later = report(List.of(practice("2", "v7:same", Comparison.COMPARABLE)));

        assertThat(later.changeSince(UUID.randomUUID(), true, baseline, Map.of("1", "v7:same", "2", "v7:same"))
                        .setup())
                .isEqualTo(ReviewDifference.SAME);
    }

    @Test
    void shouldDetectACorrectionEvenWhenBothReportsRecordedTheSameDigest() {
        var baseline = report(List.of(practice("1", "v6:old", Comparison.FIRST_SCAN)));
        var later = report(List.of(practice("2", "v6:old", Comparison.COMPARABLE)));

        assertThat(later.changeSince(UUID.randomUUID(), true, baseline, Map.of("1", "v7:one", "2", "v7:two"))
                        .setup())
                .isEqualTo(ReviewDifference.CHANGED);
    }

    @Test
    void shouldUseTheRecordedDigestOnlyForTheMissingVersion() {
        var baseline = report(List.of(practice("1", "v7:same", Comparison.FIRST_SCAN)));
        var later = report(List.of(practice("2", "v6:old", Comparison.COMPARABLE)));

        assertThat(later.changeSince(UUID.randomUUID(), true, baseline, Map.of("2", "v7:same"))
                        .setup())
                .isEqualTo(ReviewDifference.SAME);
    }

    private static ScanPracticeReportDTO practice(String version, String digest, Comparison comparison) {
        return new ScanPracticeReportDTO(
                "7",
                version,
                1,
                "names-issue",
                "Names the issue",
                digest,
                new ScanCountsDTO(1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0),
                true,
                new ReviewMethodDTO(null, 1, "model", List.of()),
                comparison,
                ReviewPracticeStatus.DONE,
                null);
    }

    private static FrozenScanReport report(ReasonCountDTO... reasons) {
        return report(List.of(), reasons);
    }

    private static FrozenScanReport report(List<ScanPracticeReportDTO> practices, ReasonCountDTO... reasons) {
        return new FrozenScanReport(
                1,
                true,
                null,
                Comparison.FIRST_SCAN,
                new ScanCountsDTO(1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0),
                new ProblemChangesDTO(0, 0, 0, 0),
                practices,
                List.of(reasons),
                List.of(reasons),
                new RemovalGuardDTO(RemovalGuardState.NOT_NEEDED, 0, 0),
                false,
                0,
                0);
    }
}
