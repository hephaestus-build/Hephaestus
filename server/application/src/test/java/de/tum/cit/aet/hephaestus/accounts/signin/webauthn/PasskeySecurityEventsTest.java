package de.tum.cit.aet.hephaestus.accounts.signin.webauthn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.core.EventListenerMethodMetadata;

class PasskeySecurityEventsTest extends BaseUnitTest {
    @Test
    void shouldKeepPasskeyAuditEventsOutOfThePublicationRegistry() throws NoSuchMethodException {
        var metadata = EventListenerMethodMetadata.all();
        assertThat(metadata.triggersRegistry(
                        PasskeySecurityEvents.class.getMethod("success", PasskeySecurityEvents.PasskeySuccess.class)))
                .isFalse();
        assertThat(metadata.triggersRegistry(
                        PasskeySecurityEvents.class.getMethod("failure", PasskeySecurityEvents.PasskeyFailure.class)))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = AuthEvent.EventType.class,
            names = {"PASSKEY_CHANGED", "PASSKEY_VERIFIED"})
    void shouldRefuseToCommitAPasskeyChangeWhenItsAuditCannotBeWritten(AuthEvent.EventType type) {
        var writer = mock(AuthEventWriter.class);
        when(writer.writeInCurrentTransaction(any())).thenReturn(false);
        var security = new PasskeySecurityEvents(
                new AuthEventLogger(writer, _ -> null), mock(ApplicationEventPublisher.class), Clock.systemUTC());

        assertThatThrownBy(() -> security.success(new PasskeySecurityEvents.PasskeySuccess(1L, type, "verified")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The passkey audit could not be recorded");
    }
}
