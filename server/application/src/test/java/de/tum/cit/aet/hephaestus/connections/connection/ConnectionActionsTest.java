package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.contract.Integration.Operation;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionActionsTest {
    @Test
    void shouldStopQueuedWritesButPermitWithdrawalWhenReadOnly() {
        for (var action : Operation.values()) {
            assertThat(ConnectionActions.allowed(Set.of(action), action, false)).isTrue();
            assertThat(ConnectionActions.allowed(Set.of(), action, false)).isFalse();
            assertThat(ConnectionActions.allowed(Set.of(), action, true))
                    .isEqualTo(Set.of(
                                    Operation.REACT,
                                    Operation.COMMENT,
                                    Operation.REPLY,
                                    Operation.DIRECT_MESSAGE,
                                    Operation.ANNOUNCE)
                            .contains(action));
        }
    }
}
