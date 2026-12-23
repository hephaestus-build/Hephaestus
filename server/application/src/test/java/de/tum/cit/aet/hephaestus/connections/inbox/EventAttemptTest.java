package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.json.JsonMapper;

class EventAttemptTest extends BaseUnitTest {

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldPassARefusedWriteThroughTheCatchOfAHandlersOwnFailedWrite(RuntimeException refused) {
        List<String> after = new ArrayList<>();

        assertThatThrownBy(() -> RejectedInboxWrite.during(refused, attempt -> {
                    try {
                        attempt.claim("step");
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
        assertThatThrownBy(() -> RejectedInboxWrite.during(refused, attempt -> {
                    try {
                        attempt.claim("step");
                    } catch (RuntimeException contained) {
                        assertThat(contained).cause().isSameAs(refused);
                    }
                }))
                .isSameAs(refused);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{not json", "null", "[]"})
    void shouldKeepAnEventWithAnUnreadablePayloadForAReplayAndNotCallItsHandler(String payload) {
        var called = new AtomicBoolean();
        var handler = new ProviderEventHandler<Payload>() {
            @Override
            public EventTypeKey key() {
                return new EventTypeKey(IntegrationKind.GITHUB, "repository.issues");
            }

            @Override
            public Class<Payload> payloadType() {
                return Payload.class;
            }

            @Override
            public void handle(Payload read, EventAttempt attempt) {
                called.set(true);
            }
        };
        var inbox = new ProviderEventDispatch(
                mock(ProviderEventStore.class),
                new PassThroughTransactionTemplate(),
                JsonMapper.shared(),
                ProviderEventConsumerPropertiesFixture.defaults());
        var event = ProviderEvents.event("github.acme.api.issues", payload);

        assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox, 1, 1, event, handler))
                .isInstanceOf(PayloadParsingException.class);
        assertThat(called).isFalse();
    }

    private record Payload(@Nullable String action) {}
}
