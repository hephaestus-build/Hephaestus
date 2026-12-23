package de.tum.cit.aet.hephaestus.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperation.State;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ProviderResourceOperationTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final ProviderResourceOperation operation = new ProviderResourceOperation(
            new Resource(
                    IntegrationKind.OUTLINE,
                    "https://wiki.example.com",
                    ResourceType.SUBSCRIPTION,
                    "",
                    "subscription-1",
                    null),
            NOW);

    @Test
    void shouldWaitForTheFirstAttemptWhileItHasNotStartedOrStillRuns() {
        assertThat(operation.firstAttemptEnded()).isFalse();

        operation.transition(State.CHECKING, NOW);
        assertThat(operation.firstAttemptEnded()).isFalse();

        operation.transition(State.DISPATCHING, NOW);
        assertThat(operation.firstAttemptEnded()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = State.class,
            names = {"AWAITING_CONFIRMATION", "NEEDS_AUTHORIZATION", "CONFIRMATION_REQUIRED"})
    void shouldEndTheFirstAttemptWithEachResult(State result) {
        operation.transition(State.CHECKING, NOW);
        operation.transition(result, NOW);

        assertThat(operation.firstAttemptEnded()).isTrue();
    }

    /** The server stopped during the first attempt, so the result of the second one ends the wait. */
    @Test
    void shouldWaitForTheSecondAttemptWhenTheFirstOneNeverReported() {
        operation.transition(State.CHECKING, NOW);
        operation.transition(State.CHECKING, NOW);
        assertThat(operation.firstAttemptEnded()).isFalse();

        operation.transition(State.AWAITING_CONFIRMATION, NOW);
        assertThat(operation.firstAttemptEnded()).isTrue();
    }

    /** A fault of Hephaestus that repeats must not hold the team at its old address. */
    @Test
    void shouldEndTheFirstAttemptWithAFaultButNotWithAClaimThatWasTakenBack() {
        operation.transition(State.CHECKING, NOW);
        operation.withdrawClaim(NOW);
        assertThat(operation.firstAttemptEnded()).isFalse();

        operation.transition(State.CHECKING, NOW);
        operation.transition(State.PENDING, NOW);
        assertThat(operation.firstAttemptEnded()).isTrue();
    }

    @Test
    void shouldGiveBackOnlyThePermitOfTheAttemptThatALimitStopped() {
        operation.transition(State.CHECKING, NOW);
        operation.transition(State.DISPATCHING, NOW);
        operation.limited(NOW);
        assertThat(operation.getRemovalAttempts()).isZero();
        assertThat(operation.getState()).isEqualTo(State.AWAITING_CONFIRMATION);

        operation.transition(State.CHECKING, NOW);
        operation.transition(State.DISPATCHING, NOW);
        operation.transition(State.AWAITING_CONFIRMATION, NOW);
        operation.transition(State.CHECKING, NOW);
        operation.limited(NOW);
        assertThat(operation.getRemovalAttempts())
                .as("the earlier attempt can have reached the provider")
                .isEqualTo(1);
    }
}
