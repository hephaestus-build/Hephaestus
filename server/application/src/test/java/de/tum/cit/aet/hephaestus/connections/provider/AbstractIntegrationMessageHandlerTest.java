package de.tum.cit.aet.hephaestus.connections.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.AbstractIntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class AbstractIntegrationMessageHandlerTest extends BaseUnitTest {

    private EventPayloadDeserializer deserializer;
    private TransactionTemplate transactionTemplate;
    private AtomicReference<String> capturedPayload;

    @BeforeEach
    void setUp() {
        deserializer = mock(EventPayloadDeserializer.class);
        transactionTemplate = mock(TransactionTemplate.class);
        lenient()
                .doAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    Consumer<TransactionStatus> callback = invocation.getArgument(0);
                    callback.accept(null);
                    return null;
                })
                .when(transactionTemplate)
                .executeWithoutResult(any());
        capturedPayload = new AtomicReference<>();
    }

    @Test
    void key_returnsConstructorKey() {
        TestHandler handler = new TestHandler(IntegrationKind.GITHUB, "repository.issues");
        assertThat(handler.key()).isEqualTo(new EventTypeKey(IntegrationKind.GITHUB, "repository.issues"));
    }

    @Test
    void matchingSubject_deserializesAndDispatches() throws IOException {
        TestHandler handler = new TestHandler(IntegrationKind.GITHUB, "repository.issues");
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn("github.org.repo.issues");
        when(deserializer.deserialize(msg, String.class)).thenReturn("payload");

        handler.onMessage(msg);

        assertThat(capturedPayload.get()).isEqualTo("payload");
        verify(transactionTemplate).executeWithoutResult(any());
    }

    @Test
    void mismatchedSubject_rejected() throws IOException {
        TestHandler handler = new TestHandler(IntegrationKind.GITHUB, "repository.issues");
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn("github.org.repo.pull_request");

        handler.onMessage(msg);

        verify(deserializer, never()).deserialize(any(), any());
        assertThat(capturedPayload.get()).isNull();
    }

    @Test
    @DisplayName("tag_push subject is rejected by a 'push' handler (suffix-overlap guard)")
    void suffixOverlap_isNotMatchedByLastSegmentRule() throws IOException {
        TestHandler handler = new TestHandler(IntegrationKind.GITLAB, "push");
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn("gitlab.?connection.7.tag_push");

        handler.onMessage(msg);

        verify(deserializer, never()).deserialize(any(), any());
        assertThat(capturedPayload.get()).isNull();
    }

    @Test
    void deserializeIOException_translatesToPayloadParsing() throws IOException {
        TestHandler handler = new TestHandler(IntegrationKind.GITLAB, "merge_request");
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn("gitlab.?connection.7.merge_request");
        when(deserializer.deserialize(msg, String.class)).thenThrow(new IOException("bad json"));

        assertThatThrownBy(() -> handler.onMessage(msg))
                .isInstanceOf(PayloadParsingException.class)
                .hasMessageContaining("Payload parsing failed");
    }

    @Test
    void runtimeException_propagates() throws IOException {
        TestHandler handler = new TestHandler(IntegrationKind.GITLAB, "merge_request") {
            @Override
            protected void handleEvent(String eventPayload) {
                throw new RuntimeException("boom");
            }
        };
        ProviderEvent msg = mock(ProviderEvent.class);
        when(msg.subject()).thenReturn("gitlab.?connection.7.merge_request");
        when(deserializer.deserialize(msg, String.class)).thenReturn("payload");

        assertThatThrownBy(() -> handler.onMessage(msg))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("boom");
    }

    @Test
    void blankEventType_rejected() {
        assertThatThrownBy(() -> new TestHandler(IntegrationKind.GITHUB, "  "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullKind_rejected() {
        assertThatThrownBy(() -> new TestHandler(null, "push")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void eventTypeWithTrailingDot_rejected() {
        assertThatThrownBy(() -> new TestHandler(IntegrationKind.GITHUB, "repository."))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("last segment");
    }

    private class TestHandler extends AbstractIntegrationMessageHandler<String> {

        TestHandler(@Nullable IntegrationKind kind, String eventType) {
            super(kind, eventType, String.class, deserializer, transactionTemplate);
        }

        @Override
        protected void handleEvent(String eventPayload) {
            capturedPayload.set(eventPayload);
        }
    }
}
