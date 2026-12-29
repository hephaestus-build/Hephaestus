package de.tum.cit.aet.hephaestus.operations.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.operations.settings.spi.PublicUsagePolicy;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class PublicUsageServiceTest extends BaseUnitTest {
    private final PublicUsagePolicy policy = mock(PublicUsagePolicy.class);
    private final Reviews reviews = mock(Reviews.class);
    private final PublicUsageService service = new PublicUsageService(policy, reviews);

    @Test
    void shouldShowTheTotalsFromFivePeopleOnAndCountThemOnce() {
        when(policy.allowed()).thenReturn(true);
        when(reviews.usage()).thenReturn(new Reviews.Usage(1, 5, 12));

        assertThat(service.read().figures()).isEqualTo(new PublicUsageFiguresDTO(1L, 5L, 12L));
        service.read();

        verify(reviews).usage();
    }

    @Test
    void shouldShowNoTotalBelowFivePeople() {
        when(policy.allowed()).thenReturn(true);
        when(reviews.usage()).thenReturn(new Reviews.Usage(3, 4, 900));

        assertThat(service.read().figures()).isNull();
    }

    @Test
    void shouldAnswerNotFoundFromTheNextReadAfterThePageWentOff() {
        when(policy.allowed()).thenReturn(false, true, false);
        when(reviews.usage()).thenReturn(new Reviews.Usage(1, 5, 12));

        assertThatThrownBy(service::read).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(reviews);
        assertThat(service.read().figures()).isNotNull();
        assertThatThrownBy(service::read).isInstanceOf(ResponseStatusException.class);
    }
}
