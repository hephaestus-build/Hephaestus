package de.tum.cit.aet.hephaestus.connections.repair;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepair.State;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ProviderResourceRepairTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final ProviderResourceRepair repair = new ProviderResourceRepair(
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
        assertThat(repair.firstAttemptEnded()).isFalse();

        repair.transition(State.CHECKING, NOW);
        assertThat(repair.firstAttemptEnded()).isFalse();

        repair.transition(State.DISPATCHING, NOW);
        assertThat(repair.firstAttemptEnded()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = State.class,
            names = {"AWAITING_CONFIRMATION", "NEEDS_AUTHORIZATION", "CONFIRMATION_REQUIRED"})
    void shouldEndTheFirstAttemptWithEachResult(State result) {
        repair.transition(State.CHECKING, NOW);
        repair.transition(result, NOW);

        assertThat(repair.firstAttemptEnded()).isTrue();
    }

    /** The server stopped during the first attempt, so the result of the second one ends the wait. */
    @Test
    void shouldWaitForTheSecondAttemptWhenTheFirstOneNeverReported() {
        repair.transition(State.CHECKING, NOW);
        repair.transition(State.CHECKING, NOW);
        assertThat(repair.firstAttemptEnded()).isFalse();

        repair.transition(State.AWAITING_CONFIRMATION, NOW);
        assertThat(repair.firstAttemptEnded()).isTrue();
    }

    /** A fault of Hephaestus that repeats must not hold the team at its old address. */
    @Test
    void shouldEndTheFirstAttemptWithAFaultButNotWithAClaimThatWasTakenBack() {
        repair.transition(State.CHECKING, NOW);
        repair.withdrawClaim(NOW);
        assertThat(repair.firstAttemptEnded()).isFalse();

        repair.transition(State.CHECKING, NOW);
        repair.transition(State.PENDING, NOW);
        assertThat(repair.firstAttemptEnded()).isTrue();
    }
}
