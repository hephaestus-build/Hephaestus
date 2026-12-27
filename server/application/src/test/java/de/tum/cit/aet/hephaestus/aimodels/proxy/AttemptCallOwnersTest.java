package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallFence;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallOwner;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.call.GatewayAttempts;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** An attempt source without its fence or its limits would have every call admitted, so the server refuses to start. */
@Tag("unit")
class AttemptCallOwnersTest {

    @Test
    void shouldFindTheOwnerOfEachSource() {
        var turn = owner(AttemptCallFence.class, CallSource.TURN);
        var owners = withFences(List.of(
                turn,
                owner(AttemptCallFence.class, CallSource.MENTOR),
                owner(AttemptCallFence.class, CallSource.REVIEW)));

        assertThat(owners.fence(CallSource.TURN)).isSameAs(turn);
        assertThat(owners.decidesAtSend(CallSource.REVIEW))
                .as("a review's fence asks every rule itself")
                .isTrue();
        assertThat(owners.decidesAtSend(CallSource.TURN)).isFalse();
        assertThat(owners.limits(CallSource.TURN))
                .as("its turn's ceiling bounds a turn's calls")
                .isNull();
    }

    @Test
    void shouldRefuseASourceWithoutAnOwner() {
        var fences = each(AttemptCallFence.class, CallSource.TURN, CallSource.REVIEW);

        assertThatThrownBy(() -> withFences(fences))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AttemptCallFence")
                .hasMessageContaining("MENTOR");
    }

    @Test
    void shouldRefuseASourceWhoseWorkNothingLimits() {
        var limits = each(AttemptCallLimits.class, CallSource.REVIEW);

        assertThatThrownBy(() -> with(each(AttemptCallFence.class, CallSource.values()), limits))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AttemptCallLimits")
                .hasMessageContaining("MENTOR");
    }

    @Test
    void shouldRefuseTwoOwnersOfOneSource() {
        var fences = List.of(
                owner(AttemptCallFence.class, CallSource.TURN),
                owner(AttemptCallFence.class, CallSource.MENTOR),
                owner(AttemptCallFence.class, CallSource.TURN));

        assertThatThrownBy(() -> withFences(fences))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("two owners for TURN");
    }

    private static AttemptCallOwners withFences(List<AttemptCallFence> fences) {
        return with(fences, each(AttemptCallLimits.class, CallSource.REVIEW, CallSource.MENTOR));
    }

    private static AttemptCallOwners with(List<AttemptCallFence> fences, List<AttemptCallLimits> limits) {
        return new AttemptCallOwners(
                each(GatewayAttempts.class, CallSource.REVIEW, CallSource.TURN),
                each(AttemptCallScope.class, CallSource.values()),
                each(AttemptCallBilling.class, CallSource.values()),
                fences,
                limits);
    }

    private static <T extends CallOwner> List<T> each(Class<T> port, CallSource... sources) {
        return Stream.of(sources).map(source -> owner(port, source)).toList();
    }

    private static <T extends CallOwner> T owner(Class<T> port, CallSource source) {
        T owner = mock(port);
        when(owner.source()).thenReturn(source);
        return owner;
    }
}
