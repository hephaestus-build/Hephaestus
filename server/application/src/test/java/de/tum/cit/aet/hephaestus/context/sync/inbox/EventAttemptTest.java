package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import tools.jackson.core.JacksonException;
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
        var handler = decodingHandler(called);
        var event = ProviderEvents.event("github.acme.api.issues", payload);

        assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox(), 1, 1, event, handler))
                .isInstanceOf(PayloadParsingException.class);
        assertThat(called).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = 42L)
    void shouldGiveTheHandlerTheStoredWorkspaceAndReceipt(@Nullable Long workspaceId) {
        var receivedAt = Instant.parse("2026-12-28T08:00:00Z");
        String name = workspaceId == null ? "installation.installation" : "repository.issues";
        var stored = new ProviderEvent(
                workspaceId == null ? "github._._.installation" : "github.acme.api.issues",
                ProviderEvents.details(),
                "{}".getBytes(StandardCharsets.UTF_8),
                receivedAt);
        var claimed = new ProviderEventStore.Claimed(1, workspaceId, stored, 2, 1, 1, null);
        var delivered = new AtomicReference<Event>();
        EventHandler handler = new EventHandler() {
            @Override
            public String tool() {
                return "github";
            }

            @Override
            public String eventName() {
                return name;
            }

            @Override
            public Answer handle(Event event, EventSteps steps) {
                delivered.set(event);
                return new Answer.Done();
            }
        };

        StoredEventHandling.dispatch(inbox(), claimed, handler);

        assertThat(delivered.get()).isEqualTo(new Event("github", name, workspaceId, receivedAt, "{}", null, null));
    }

    @Test
    void shouldRejectInvalidUtf8BeforeInvokingTheHandler() {
        var called = new AtomicBoolean();
        EventHandler handler = new EventHandler() {
            @Override
            public String tool() {
                return "github";
            }

            @Override
            public String eventName() {
                return "repository.issues";
            }

            @Override
            public Answer handle(Event event, EventSteps steps) {
                called.set(true);
                return new Answer.Done();
            }
        };
        var event = ProviderEvents.event(
                "github.acme.api.issues", new byte[] {(byte) 0xc3, 0x28}, ProviderEvents.details());

        assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox(), 1, 1, event, handler))
                .isInstanceOfSatisfying(PayloadParsingException.class, failure -> {
                    assertThat(ProviderEventErrorHandler.diagnosticCause(failure))
                            .isSameAs(failure);
                    assertThat(failure.getSuppressed()).singleElement().isInstanceOf(CharacterCodingException.class);
                });
        assertThat(called).isFalse();
    }

    @Test
    void shouldReadUtf8WithTheByteOrderMark() {
        var called = new AtomicBoolean();
        var event = ProviderEvents.event("github.acme.api.issues", "\uFEFF{\"action\":\"opened\"}");

        StoredEventHandling.dispatch(inbox(), 1, 1, event, decodingHandler(called));

        assertThat(called).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{not json", "[]"})
    void shouldReportOnlyTheTypeOfTheDecodeFailure(String payload) {
        Throwable original = catchThrowable(
                () -> JsonMapper.shared().readValue(payload.getBytes(StandardCharsets.UTF_8), Payload.class));
        assertThat(original).isInstanceOf(JacksonException.class);
        String expected = ProviderEventErrorHandler.diagnosticCause(Objects.requireNonNull(original))
                .getClass()
                .getName();
        var event = ProviderEvents.event("github.acme.api.issues", payload);
        var handler = decodingHandler(new AtomicBoolean());

        assertThatThrownBy(() -> StoredEventHandling.dispatch(inbox(), 1, 1, event, handler))
                .isInstanceOfSatisfying(
                        PayloadParsingException.class,
                        failure -> assertThat(failure.reportedClass()).isEqualTo(expected));
    }

    @Test
    void shouldRefuseAReportedFailureThatIsNotAClassName() {
        assertThat(PayloadParsingException.reported("content at line 1").reportedClass())
                .isNull();
    }

    private static EventHandler decodingHandler(AtomicBoolean called) {
        var handler = new ProviderEventHandling<Payload>() {
            @Override
            public String tool() {
                return "github";
            }

            @Override
            public String eventName() {
                return "repository.issues";
            }

            @Override
            protected Class<Payload> payloadType() {
                return Payload.class;
            }

            @Override
            protected void handlePayload(Event delivery, Payload payload, EventSteps attempt) {
                called.set(true);
            }
        };
        TestEventAttempt.configure(handler, new PassThroughTransactionTemplate());
        return handler;
    }

    private static ProviderEventDispatch inbox() {
        return new ProviderEventDispatch(
                mock(ProviderEventStore.class),
                new PassThroughTransactionTemplate(),
                ProviderEventConsumerPropertiesFixture.defaults());
    }

    private record Payload(@Nullable String action) {}
}
