package de.tum.cit.aet.hephaestus.operations.installation.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.operations.installation.settings.spi.PublicUsagePolicy;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.reviews.history.contract.Reviews;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class PublicUsageServiceTest extends BaseUnitTest {
    private final OrganizationContext first = new OrganizationContext(1, "first.example.test", true);
    private final PublicUsagePolicy policy = mock(PublicUsagePolicy.class);
    private final Reviews reviews = mock(Reviews.class);
    private final PublicUsageService service = new PublicUsageService(policy, reviews);

    @Test
    void shouldCachePublicTotalsSeparatelyForEachOrganization() {
        when(policy.allowed()).thenReturn(true);
        var second = new OrganizationContext(2, "second.example.test", false);
        when(reviews.usage()).thenReturn(new Reviews.Usage(1, 5, 12), new Reviews.Usage(3, 9, 44));

        assertThat(first.bind().call(service::read).figures()).isEqualTo(new PublicUsageFiguresDTO(1L, 5L, 12L));
        assertThat(second.bind().call(service::read).figures()).isEqualTo(new PublicUsageFiguresDTO(3L, 9L, 44L));
        assertThat(first.bind().call(service::read).figures()).isEqualTo(new PublicUsageFiguresDTO(1L, 5L, 12L));

        verify(reviews, times(2)).usage();
    }

    @Test
    void shouldShowNoTotalBelowFivePeople() {
        when(policy.allowed()).thenReturn(true);
        when(reviews.usage()).thenReturn(new Reviews.Usage(3, 4, 900));

        assertThat(first.bind().call(service::read).figures()).isNull();
    }

    @Test
    void shouldAnswerNotFoundFromTheNextReadAfterThePageWentOff() {
        when(policy.allowed()).thenReturn(false, true, false);
        when(reviews.usage()).thenReturn(new Reviews.Usage(1, 5, 12));

        assertThatThrownBy(() -> first.bind().call(service::read)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(reviews);
        assertThat(first.bind().call(service::read).figures()).isNotNull();
        assertThatThrownBy(() -> first.bind().call(service::read)).isInstanceOf(ResponseStatusException.class);
    }
}
