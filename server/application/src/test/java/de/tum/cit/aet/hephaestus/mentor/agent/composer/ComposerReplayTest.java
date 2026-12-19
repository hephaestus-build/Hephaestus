package de.tum.cit.aet.hephaestus.mentor.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.reviews.agent.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Each replay case admits the packages it records: the composer loop, given the same sealed basis and the same model
 * answers, prepares the same feedback, withholds the same destinations and records the same stops. The Node loop of a
 * {@code review_compose} run replays every case over a loopback gateway to the server side. A recorded case
 * replays a live model's answers, so its outcome is exact. With {@code UPDATE_COMPOSITION_REPLAYS=1}, a case whose
 * outcome differs is rewritten from what the loop admits and fails; review the diff and run again without it.
 */
@Tag("unit")
class ComposerReplayTest {
    private static final boolean UPDATE = "1".equals(System.getenv("UPDATE_COMPOSITION_REPLAYS"));

    static List<String> cases() throws IOException {
        return ComposerReplay.names();
    }

    @ParameterizedTest
    @MethodSource("cases")
    void shouldAdmitTheRecordedPackagesWhenTheComposerReplaysTheModelsAnswers(String name) throws Exception {
        var replay = ComposerReplay.load(name);
        var outcome =
                ComposerReplay.node(replay, ComposerReplay.replayed(replay)).toJson();
        if (UPDATE && !replay.path("expected").equals(outcome)) {
            replay.set("expected", outcome);
            ComposerReplay.write(name, replay);
            // A Gradle daemon can keep the variable after the build that set it, so a rewrite never passes.
            fail(name + " was rewritten: review the diff, then run again without UPDATE_COMPOSITION_REPLAYS");
        }
        assertThat(replay.path("expected")).as(name).isEqualTo(outcome);
    }

    /**
     * A composition renders every session and every check from its retained inputs. It reads them once for its
     * attempt, and it checks their custody on every route, so an erasure still stops the next call.
     */
    @Test
    void shouldReadTheRetainedInputsOnceWhileEverySessionAndCheckRendersFromThem() throws Exception {
        var replay = ComposerReplay.load("pull-request-recorded");
        var state = new ComposerReplay.Server(ComposerReplay.basis(replay));

        ComposerReplay.node(state, ComposerReplay.replayed(replay), true);

        verify(state.continuation, times(1)).retained(state.job);
        verify(state.continuation, atLeast(3)).requireRetained(state.job);
    }

    /**
     * A final attempt withholds as not composed every destination that no decision reached (ADR 0086 decision 14): the
     * review on the work only while no attempt accepted it, and each private destination that its practices route to.
     */
    @ParameterizedTest
    @ValueSource(strings = {"pull-request-recorded", "resumed-private"})
    void shouldWithholdAsNotComposedExactlyTheDestinationsThatNoDecisionReached(String name) throws Exception {
        var replay = ComposerReplay.load(name);
        var basis = ComposerReplay.basis(replay);
        var state = new ComposerReplay.Server(basis);
        var identity = new ResultAdmissionService.AdmissionIdentity(
                state.job.getId(), state.job.getWorkspaceId(), state.job.getAttempt(), ComposerReplay.RUN);
        var expected = EnumSet.noneOf(FeedbackDestination.class);
        replay.path("expected")
                .path("packages")
                .forEach(composed -> composed.path("composition")
                        .forEach(piece -> expected.add(FeedbackDestination.valueOf(
                                piece.path("destination").asString()))));
        if (basis.reviewedEarlier()) expected.remove(FeedbackDestination.ON_WORK);
        else assertThat(expected).contains(FeedbackDestination.ON_WORK);

        state.closing().withholdOpen(state.job, identity, CompositionStop.RETRIES_EXHAUSTED);

        var withheld = EnumSet.noneOf(FeedbackDestination.class);
        state.accepted.forEach(
                withheldPackage -> withheldPackage.composition().forEach(piece -> withheld.add(piece.destination())));
        assertThat(withheld).isEqualTo(expected);
    }
}
