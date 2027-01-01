package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionActionsTest {
    @Test
    void shouldStopQueuedWritesButPermitWithdrawalWhenReadOnly() {
        for (var action : Operation.values()) {
            assertThat(ConnectionActions.allowed(true, action, false)).isTrue();
            assertThat(ConnectionActions.allowed(false, action, false)).isFalse();
            assertThat(ConnectionActions.allowed(false, action, true))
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
