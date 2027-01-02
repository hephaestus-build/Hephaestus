package de.tum.cit.aet.hephaestus.accounts.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.signin.auth.AccountAuditCaller;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditActor;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditActorKind;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ElevatedAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Both ledgers must read the same elevation decision, and must scope it to one workspace. */
class ConfigAuditElevationTest extends BaseUnitTest {

    @AfterEach
    void clearRequestState() {
        TransactionSynchronizationManager.clear();
        SecurityContextHolder.clearContext();
    }

    record Snapshot(String name) implements ConfigAuditSnapshot {}

    @ParameterizedTest
    @CsvSource({"7, true", "8, false", ", false"})
    void shouldWriteTheAnswerForTheEntryWorkspaceInBothLedgers(@Nullable Long workspaceId, boolean expected) {
        authenticate();
        var elevation = mock(ElevatedAccess.class);
        if (workspaceId != null) {
            when(elevation.grantId(workspaceId)).thenReturn(expected ? 86L : null);
        }

        var settings = mock(ConfigAuditEventRepository.class);
        var recorder = new ConfigAuditRecorder(
                settings,
                new AccountAuditCaller(),
                Clock.systemUTC(),
                elevation,
                Optional.empty(),
                Optional.empty(),
                ConfigAuditRecorderTest.scopes());
        var snapshot = new Snapshot("Review");
        TransactionSynchronizationManager.setActualTransactionActive(true);
        recorder.record(
                workspaceId == null
                        ? ConfigAuditEntry.instanceCreated(
                                ConfigAuditEntityType.LEARNING_CATALOG_ENTRY, "review", snapshot)
                        : ConfigAuditEntry.created(ConfigAuditEntityType.LEARNING_ENTRY, 1L, workspaceId, snapshot));
        var change = ArgumentCaptor.forClass(ConfigAuditEvent.class);
        verify(settings).save(change.capture());
        assertThat(change.getValue().getWorkspaceId()).isEqualTo(workspaceId);
        assertThat(change.getValue().isElevatedViaInstanceAdmin()).isEqualTo(expected);

        var writer = mock(AuthEventWriter.class);
        when(writer.write(any())).thenReturn(true);
        new AuthEventLogger(writer, elevation)
                .event(AuthEvent.EventType.WORKSPACE_ELEVATION, AuthEvent.Result.SUCCESS)
                .account(42L)
                .workspace(workspaceId)
                .record();
        var event = ArgumentCaptor.forClass(AuthEventData.class);
        verify(writer).write(event.capture());
        assertThat(event.getValue().workspaceId()).isEqualTo(workspaceId);
        assertThat(event.getValue().emergencyAccessId()).isEqualTo(expected ? 86L : null);
        assertThat(change.getValue().getEmergencyAccessId())
                .isEqualTo(event.getValue().emergencyAccessId());

        if (workspaceId == null) {
            verifyNoInteractions(elevation);
        } else {
            verify(elevation, times(2)).grantId(workspaceId);
        }
    }

    @Test
    void shouldKeepUnauthenticatedBackgroundWorkAsSystemAndUnelevated() {
        ConfigAuditActor actor = new AccountAuditCaller().configurationActor(86L);

        assertThat(actor.kind()).isEqualTo(ConfigAuditActorKind.SYSTEM);
        assertThat(actor.emergencyAccessId()).isNull();
    }

    private static void authenticate() {
        Jwt.Builder builder = Jwt.withTokenValue("test").header("alg", "none").subject("42");
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(builder.build()));
    }
}
