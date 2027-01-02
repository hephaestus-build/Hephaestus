package de.tum.cit.aet.hephaestus.ai.models;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class InstanceLlmSettingsServiceTest extends BaseUnitTest {

    @Mock
    private InstanceLlmSettingsRepository settingsRepository;

    @Mock
    private AuditLog llmSettingsAudit;

    private InstanceLlmSettingsService settingsService;

    @BeforeEach
    void setUp() {
        settingsService = new InstanceLlmSettingsService(settingsRepository, llmSettingsAudit);
    }

    @Test
    void shouldRefuseMoreThanTheInstallationAllowsWithoutChangingTheGlobalSettings() {
        when(settingsRepository.lockInstallationLimit()).thenReturn(Optional.of(BigDecimal.TEN));
        assertThatThrownBy(() -> settingsService.setPersonalBudgets(new BigDecimal("10.01"), BigDecimal.ONE))
                .isInstanceOf(InvalidInputException.class);
        verify(settingsRepository, never()).setPersonalCaps(any(), any());
        settingsService.setPersonalBudgets(BigDecimal.TEN, BigDecimal.ONE);
        verify(settingsRepository).setPersonalCaps(BigDecimal.TEN, BigDecimal.ONE);
        settingsService.setPersonalBudgets(null, null);
        verify(settingsRepository).setPersonalCaps(null, null);
        verify(settingsRepository, never()).save(any());
    }

    @Nested
    class AuditWiring {

        @Test
        void updateAuditsThePersistedFlagNotTheRequestedOne() {
            InstanceLlmSettings existing = new InstanceLlmSettings();
            existing.setAllowWorkspaceConnections(true);
            when(settingsRepository.findByIdForUpdate(InstanceLlmSettingsService.SINGLETON_ID))
                    .thenReturn(Optional.of(existing));
            when(settingsRepository.save(any(InstanceLlmSettings.class))).thenAnswer(inv -> inv.getArgument(0));

            InstanceLlmSettings saved =
                    settingsService.update(new UpdateInstanceLlmSettingsRequestDTO("api.openai.com", null));

            assertThat(saved.getAllowedEgressHosts()).isEqualTo("api.openai.com");
            assertThat(saved.isAllowWorkspaceConnections())
                    .as("a patch that omits the flag must leave it alone")
                    .isTrue();

            verify(llmSettingsAudit)
                    .adminAction(new AdminAction.ModelSettingsChanged(saved.isAllowWorkspaceConnections()));
        }
    }
}
