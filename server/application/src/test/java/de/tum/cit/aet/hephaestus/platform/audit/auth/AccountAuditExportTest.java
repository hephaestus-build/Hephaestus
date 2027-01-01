package de.tum.cit.aet.hephaestus.platform.audit.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditExport;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class AccountAuditExportTest extends BaseUnitTest {
    @Test
    void shouldLeaveOperatorActionsAndOtherAccountsOutOfThePortableHistory() {
        var repository = mock(AuthEventRepository.class);
        var since = Instant.parse("2026-01-01T00:00:00Z");
        doCallRealMethod().when(repository).portableEvents(47L, since);
        when(repository.findByAccountSince(47L, since))
                .thenReturn(List.of(
                        event(AuthEvent.EventType.IMPERSONATION_END),
                        event(AuthEvent.EventType.IMPERSONATION_BEGIN),
                        event(AuthEvent.EventType.LOGIN)));

        assertThat(repository.portableEvents(47L, since))
                .containsExactly(new AuditExport.Entry(Instant.EPOCH, "LOGIN", "SUCCESS", null, "client"));
    }

    private static AuthEvent event(AuthEvent.EventType type) {
        var data = new AuthEventData(type, AuthEvent.Result.SUCCESS, 47L, 73L, null, null, null, null, "private", null);
        return AuthEvent.create(data, 1L, Instant.EPOCH, null, "client");
    }
}
