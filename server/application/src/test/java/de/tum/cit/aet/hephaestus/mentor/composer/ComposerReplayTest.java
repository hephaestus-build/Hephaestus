package de.tum.cit.aet.hephaestus.mentor.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextPolicy;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;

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
     * A review that repeats a key goes back to the model with the kind of the key. The model's next review is
     * published. Without one, the review is withheld as not composed.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSendARepeatedCredentialBackToTheModelAndWithholdAReviewThatKeepsIt(boolean corrected) throws Exception {
        String token = "ghp" + "_" + "a1B2c3D4e5F6g7H8i9J0";
        var replay = ComposerReplay.load("pull-request-corrected");
        var review = replay.path("responses").get(1);
        var publication = replay.path("responses").get(2);
        var repeating = (ObjectNode) review.deepCopy();
        repeating.withObject("/arguments/summary").put("body", "Revoke `" + token + "`.");
        var responses = replay.putArray("responses").add(repeating);
        if (corrected) responses.add(review).add(publication);
        var state = new ComposerReplay.Server(ComposerReplay.basis(replay));
        doAnswer(invocation -> {
                    FeedbackPackage checked = invocation.getArgument(1);
                    for (var piece : checked.composition()) {
                        var refusal = FeedbackTextPolicy.suppliedBy(List.of()).refusal(piece, Set.of());
                        if (refusal != null)
                            throw new FeedbackTextRefusedException(
                                    piece.destination(), refusal.rule().name(), refusal.field(), refusal.kind());
                    }
                    return null;
                })
                .when(state.compositionAdmissions)
                .checkPackage(any(), any());
        var requests = new ArrayList<String>();
        var answers = ComposerReplay.replayed(replay);

        ComposerReplay.node(
                state,
                body -> {
                    requests.add(new String(body, StandardCharsets.UTF_8));
                    return answers.apply(body);
                },
                true);

        assertThat(requests.get(1)).contains("The summary repeats a key, token or password (GitHub token)");
        assertThat(state.accepted.stream().flatMap(accepted -> accepted.composition().stream()))
                .allSatisfy(piece -> assertThat(piece.toString()).doesNotContain(token))
                .filteredOn(piece -> piece.destination() == FeedbackDestination.ON_WORK)
                .singleElement()
                .satisfies(piece -> assertThat(piece.withheldReason())
                        .isEqualTo(corrected ? null : FeedbackStopReason.NOT_COMPOSED));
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
