package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

class ExhaustedClaimsTest extends BaseUnitTest {
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ExhaustedClaims exhausted = new ExhaustedClaims(mock(RunModelUsage.class), meters);

    @BeforeEach
    void start() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void clear() {
        TransactionSynchronizationManager.clearSynchronization();
        meters.close();
    }

    @Test
    void shouldCountOnlyTheWorkPlaceWhoseOutageCommitted() {
        exhausted.ended(new ReviewScope.WorkPlace(7, 11), MentorRequest.EndReason.PROVIDER_UNAVAILABLE);
        exhausted.ended(new ReviewScope.Personal(2), MentorRequest.EndReason.ATTEMPTS_EXHAUSTED);
        assertThat(count("work_place")).isZero();

        TransactionSynchronizationUtils.triggerAfterCommit();

        assertThat(count("work_place")).isEqualTo(1);
        assertThat(count("person")).isZero();
        assertThat(count("team")).isZero();
    }

    @Test
    void shouldCountNoOutageWhenTheTeamEndingRollsBack() {
        exhausted.ended(new ReviewScope.Team(7, UUID.randomUUID()), MentorRequest.EndReason.PROVIDER_UNAVAILABLE);

        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(count("team")).isZero();
    }

    private double count(String owner) {
        return meters.get(MentorMetrics.PROVIDER_UNAVAILABLE)
                .tag("owner", owner)
                .counter()
                .count();
    }
}
