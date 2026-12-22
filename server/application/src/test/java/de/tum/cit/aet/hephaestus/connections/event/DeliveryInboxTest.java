package de.tum.cit.aet.hephaestus.connections.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.inbox.RejectedInboxWrite;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

class DeliveryInboxTest extends BaseUnitTest {

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldPassARefusedWriteThroughTheCatchOfAHandlersOwnFailedWrite(RuntimeException refused) {
        List<String> after = new ArrayList<>();

        assertThatThrownBy(() -> RejectedInboxWrite.during(refused, () -> {
                    try {
                        DeliveryInbox.current().claim("step");
                    } catch (DataAccessException | TransactionException | IllegalStateException contained) {
                        after.add("contained");
                    }
                    after.add("next write");
                }))
                .isSameAs(refused);

        assertThat(after).isEmpty();
    }

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldFailTheDispatchWithTheOriginalFailureWhenAHandlerContainsTheRefusal(RuntimeException refused) {
        assertThatThrownBy(() -> RejectedInboxWrite.during(refused, () -> {
                    try {
                        DeliveryInbox.current().claim("step");
                    } catch (RuntimeException contained) {
                        assertThat(contained).cause().isSameAs(refused);
                    }
                }))
                .isSameAs(refused);
    }
}
