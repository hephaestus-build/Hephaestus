package de.tum.cit.aet.hephaestus.context.sync.api;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SyncJobProgressDTOTest extends BaseUnitTest {

    @Test
    void shouldAnswerEachValueThatARunnerReports() {
        var reported = SyncProgress.ofResource(SyncPhase.ISSUES, "Issue 4 of 9", "acme/project", 4, 9);

        assertThat(SyncJobProgressDTO.from(reported.toDetail()))
                .isEqualTo(new SyncJobProgressDTO("issues", "Issue 4 of 9", "acme/project", 4, 9));
    }

    /** The column takes any JSON, and the page renders these values as text. */
    @Test
    void shouldLeaveOutAValueThatHasAnotherType() {
        assertThat(SyncJobProgressDTO.from(Map.of("phase", 3, "currentStep", "Issues", "unitsTotal", "nine")))
                .isEqualTo(new SyncJobProgressDTO(null, "Issues", null, null, null));
    }

    @Test
    void shouldAnswerNothingForAJobThatReportedNothing() {
        assertThat(SyncJobProgressDTO.from(null)).isNull();
        assertThat(SyncJobProgressDTO.from(Map.of())).isNull();
    }
}
