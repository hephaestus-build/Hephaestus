package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ProviderResourceOperationTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final ProviderResourceOperation operation = new ProviderResourceOperation(
            new ProviderResource(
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

        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        assertThat(operation.firstAttemptEnded()).isFalse();

        operation.transition(ProviderResourceOperationState.DISPATCHING, NOW);
        assertThat(operation.firstAttemptEnded()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = ProviderResourceOperationState.class,
            names = {"AWAITING_CONFIRMATION", "NEEDS_AUTHORIZATION", "CONFIRMATION_REQUIRED"})
    void shouldEndTheFirstAttemptWithEachResult(ProviderResourceOperationState result) {
        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        operation.transition(result, NOW);

        assertThat(operation.firstAttemptEnded()).isTrue();
    }

    /** The server stopped during the first attempt, so the result of the second one ends the wait. */
    @Test
    void shouldWaitForTheSecondAttemptWhenTheFirstOneNeverReported() {
        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        assertThat(operation.firstAttemptEnded()).isFalse();

        operation.transition(ProviderResourceOperationState.AWAITING_CONFIRMATION, NOW);
        assertThat(operation.firstAttemptEnded()).isTrue();
    }

    /** A fault of Hephaestus that repeats must not hold the team at its old address. */
    @Test
    void shouldEndTheFirstAttemptWithAFaultButNotWithAClaimThatWasTakenBack() {
        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        operation.withdrawClaim(NOW);
        assertThat(operation.firstAttemptEnded()).isFalse();

        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        operation.transition(ProviderResourceOperationState.PENDING, NOW);
        assertThat(operation.firstAttemptEnded()).isTrue();
    }

    @Test
    void shouldGiveBackOnlyThePermitOfTheAttemptThatALimitStopped() {
        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        operation.transition(ProviderResourceOperationState.DISPATCHING, NOW);
        operation.limited(NOW);
        assertThat(operation.getRemovalAttempts()).isZero();
        assertThat(operation.getState()).isEqualTo(ProviderResourceOperationState.AWAITING_CONFIRMATION);

        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        operation.transition(ProviderResourceOperationState.DISPATCHING, NOW);
        operation.transition(ProviderResourceOperationState.AWAITING_CONFIRMATION, NOW);
        operation.transition(ProviderResourceOperationState.CHECKING, NOW);
        operation.limited(NOW);
        assertThat(operation.getRemovalAttempts())
                .as("the earlier attempt can have reached the provider")
                .isEqualTo(1);
    }
}
