package de.tum.cit.aet.hephaestus.reviews.practices.review.report;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ProblemChangesDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.RemovalGuardDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.scan.dto.ScanCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Comparison;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.RemovalGuardState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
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

    private static FrozenScanReport report(ReasonCountDTO... reasons) {
        return new FrozenScanReport(
                1,
                true,
                null,
                Comparison.FIRST_SCAN,
                new ScanCountsDTO(1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0),
                new ProblemChangesDTO(0, 0, 0, 0),
                List.of(),
                List.of(reasons),
                List.of(reasons),
                new RemovalGuardDTO(RemovalGuardState.NOT_NEEDED, 0, 0),
                false,
                0,
                0);
    }
}
