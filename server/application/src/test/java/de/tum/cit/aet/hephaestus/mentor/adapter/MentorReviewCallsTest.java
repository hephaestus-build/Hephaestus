package de.tum.cit.aet.hephaestus.mentor.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A sealed review's mentor call: on the route as it stands now, naming the session that it sends, with the gateway's
 * answer unchanged.
 */
@Tag("unit")
class MentorReviewCallsTest {
    private static final long WORKSPACE = 3L;
    private static final UUID ATTEMPT = UUID.fromString("2d0b4f8e-5a3c-4f3b-9a51-0c7d6e9f1b22");
    private static final Instant DEADLINE = Instant.parse("2026-12-06T10:10:00Z");
    private static final FrozenRoute FROZEN = FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L);
    private static final SealedReviewRef REVIEW = new SealedReviewRef(
            WORKSPACE, UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10"), UUID.randomUUID(), "admission");
    private static final ReviewScope SCOPE = new ReviewScope.Personal(7L);
    private static final ModelRoute ROUTE = new ModelRoute(
            WORKSPACE,
            5L,
            UsageFundingSource.WORKSPACE,
            DataHandlingTier.IN_HOUSE,
            new ModelTarget(UsageFundingSource.WORKSPACE, 12L, 11L, WORKSPACE));
    private static final WorkPlaceCompositions.Prompt PROMPT = new WorkPlaceCompositions.Prompt(
            "You review work.",
            "The work.",
            "check_package",
            "Check the complete draft.",
            "{\"type\":\"object\"}",
            "digest",
            "[]",
            null,
            List.of(),
            DEADLINE);
    private static final ReviewModelCalls.Call CALL =
            new ReviewModelCalls.Call(ATTEMPT, 4L, DEADLINE, SCOPE, FROZEN, REVIEW, PROMPT, true);

    private final MentorReviewRoutes routes = mock(MentorReviewRoutes.class);
    private final RunModelCalls gateway = mock(RunModelCalls.class);
    private final MentorReviewCalls calls = new MentorReviewCalls(routes, gateway);

    /** A route that moved since the attempt froze it is refused for good, with no call. */
    @Test
    void shouldCallNothingWhenTheRouteNoLongerRoutesToTheFrozenModel() {
        when(routes.current(SCOPE, REVIEW, FROZEN)).thenReturn(Optional.empty());

        assertThat(calls.ask(CALL)).isEqualTo(new ReviewModelCalls.Answer.Refused("ROUTE_CHANGED", true));
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @MethodSource("answers")
    void shouldAskOnTheCurrentRouteAndGiveTheAnswer(RunModelCalls.Answer answer, ReviewModelCalls.Answer expected) {
        when(routes.current(SCOPE, REVIEW, FROZEN)).thenReturn(Optional.of(ROUTE));
        when(gateway.ask(new RunModelCalls.Call(
                        ATTEMPT,
                        4L,
                        REVIEW.reviewId(),
                        DEADLINE,
                        ROUTE,
                        new RunModelCalls.Prompt(
                                "You review work.",
                                "The work.",
                                "check_package",
                                "Check the complete draft.",
                                "{\"type\":\"object\"}"),
                        "WORK_PLACE",
                        true)))
                .thenReturn(answer);

        assertThat(calls.ask(CALL)).isEqualTo(expected);
    }

    static Stream<Arguments> answers() {
        return Stream.of(
                Arguments.of(
                        new RunModelCalls.Answer.Called("{}", "upstream-model"),
                        new ReviewModelCalls.Answer.Called("{}", "upstream-model")),
                Arguments.of(new RunModelCalls.Answer.NoCall(), new ReviewModelCalls.Answer.NoCall()),
                Arguments.of(new RunModelCalls.Answer.Cut(), new ReviewModelCalls.Answer.Cut()),
                Arguments.of(
                        new RunModelCalls.Answer.Refused("CAPACITY", false),
                        new ReviewModelCalls.Answer.Refused("CAPACITY", false)),
                Arguments.of(
                        new RunModelCalls.Answer.Refused("BUDGET", true),
                        new ReviewModelCalls.Answer.Refused("BUDGET", true)));
    }
}
