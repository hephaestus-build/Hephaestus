package de.tum.cit.aet.hephaestus.mentor.composer;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The reason that a withholding stores for each cause. Only three causes have a reason of their own. */
class CompositionStopReasonTest extends BaseUnitTest {

    @ParameterizedTest
    @EnumSource(CompositionStop.class)
    void shouldRecordTheReasonOfEachCause(CompositionStop cause) {
        var expected = switch (cause.name()) {
            case "NO_AI" -> FeedbackStopReason.NO_AI;
            case "STEP_LIMIT" -> FeedbackStopReason.STEP_LIMIT;
            case "INPUTS_ERASED" -> FeedbackStopReason.EVIDENCE_NOT_PERMITTED;
            default -> FeedbackStopReason.NOT_COMPOSED;
        };
        assertThat(CompositionClosing.reasonOf(cause)).isEqualTo(expected);
    }
}
