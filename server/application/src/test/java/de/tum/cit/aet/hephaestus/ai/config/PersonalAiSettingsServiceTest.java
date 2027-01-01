package de.tum.cit.aet.hephaestus.ai.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.ai.catalog.InstanceLlmSettingsRepository.PersonalCaps;
import de.tum.cit.aet.hephaestus.ai.catalog.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.ai.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PersonalAiSettingsServiceTest extends BaseUnitTest {
    /** The caller's transaction rolls back on the exception, so the change that has no audit row does not commit. */
    @Test
    void shouldRefuseAPersonalAiChangeThatItCannotAudit() {
        var settings = mock(InstanceLlmSettingsService.class);
        when(settings.personalCaps()).thenReturn(PersonalCaps.NONE);
        when(settings.lockPersonalSettings()).thenReturn(PersonalCaps.NONE);
        var audit = mock(AuditLog.class);
        var service = new PersonalAiSettingsService(
                settings,
                mock(PersonalModelAssignmentRepository.class),
                mock(LlmModelRepository.class),
                mock(LlmModelPriceRepository.class),
                audit);
        var expected = EntityTagPrecondition.parse(service.get().etag());
        var request = new UpdatePersonalAiSettingsRequestDTO(null, null, BigDecimal.TEN, BigDecimal.ONE);
        var organization = new OrganizationContext(1, "localhost", true);
        assertThatThrownBy(() -> organization.bind().run(() -> service.update(request, expected)))
                .isInstanceOf(IllegalStateException.class);
        verify(audit).adminAction(new AdminAction.PersonalAiChanged(null, null, BigDecimal.TEN, BigDecimal.ONE));
    }
}
