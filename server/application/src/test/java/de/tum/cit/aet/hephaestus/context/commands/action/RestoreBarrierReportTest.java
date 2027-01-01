package de.tum.cit.aet.hephaestus.context.commands.action;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport.Outcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RestoreBarrierReportTest extends BaseUnitTest {

    @Test
    void shouldListEverySendWhenOnlyLaterChecksAddedToTheLiftCounts() {
        // An action admitted after the lift with an input from before the restore enters pending, and its later
        // check adds to an outcome: no count goes below the lift's.
        assertThat(RestoreBarrierReport.someNotListed(
                        Map.of(Outcome.FOUND, 3L, Outcome.ABSENT, 1L), Map.of(Outcome.FOUND, 2L, Outcome.ABSENT, 1L)))
                .isFalse();
    }

    @Test
    void shouldSayThatSomeSendsAreNotListedWhenAnOutcomeLostRows() {
        assertThat(RestoreBarrierReport.someNotListed(
                        Map.of(Outcome.FOUND, 5L), Map.of(Outcome.FOUND, 2L, Outcome.SUPPRESSED, 1L)))
                .isTrue();
    }
}
