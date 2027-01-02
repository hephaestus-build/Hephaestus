package de.tum.cit.aet.hephaestus.operations.installation.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.operations.installation.settings.PublicUsagePolicyService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.history.contract.Reviews;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class PublicUsageServiceTest extends BaseUnitTest {
    private final PublicUsagePolicyService policy = mock(PublicUsagePolicyService.class);
    private final OrganizationJobs organizations = mock(OrganizationJobs.class);
    private final PublicUsageService service = new PublicUsageService(policy, organizations, mock(Reviews.class));

    private void counts(Reviews.Usage... eachOrganization) {
        when(organizations.<Reviews.Usage>inEveryOrganization(any())).thenReturn(List.of(eachOrganization));
    }

    @Test
    void shouldCountTheWholeInstallationOnceForAllReaders() {
        when(policy.allowed()).thenReturn(true);
        counts(new Reviews.Usage(1, 2, 12), new Reviews.Usage(3, 9, 44));

        assertThat(service.read().figures()).isEqualTo(new PublicUsageFiguresDTO(4L, 11L, 56L));
        assertThat(service.read().figures()).isEqualTo(new PublicUsageFiguresDTO(4L, 11L, 56L));

        verify(organizations, times(1)).inEveryOrganization(any());
    }

    @Test
    void shouldShowNoTotalBelowFivePeopleInTheWholeInstallation() {
        when(policy.allowed()).thenReturn(true);
        counts(new Reviews.Usage(3, 2, 900), new Reviews.Usage(1, 2, 10));

        assertThat(service.read().figures()).isNull();
    }

    @Test
    void shouldAnswerNotFoundFromTheNextReadAfterThePageWentOff() {
        when(policy.allowed()).thenReturn(false, true, false);
        counts(new Reviews.Usage(1, 5, 12));

        assertThatThrownBy(service::read).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(organizations);
        assertThat(service.read().figures()).isNotNull();
        assertThatThrownBy(service::read).isInstanceOf(ResponseStatusException.class);
    }
}
