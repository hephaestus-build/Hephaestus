package de.tum.cit.aet.hephaestus.integration.scm.domain.user;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** A transaction that admitted a person's write wakes the restricted-identity sweep after it commits (#6185). */
class ErasedScmPeopleWakeUpIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonProcessingSuppression suppression;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private PlatformTransactionManager transactions;

    /** A profile write in REQUIRES_NEW inside a roster transaction commits on its own, and wakes the sweep itself. */
    @Test
    void shouldWakeTheSweepAfterAnInnerCommitWhileTheOuterTransactionRollsBack() {
        long provider = Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId());
        var wakeUps = new AtomicInteger();
        var erased = new ErasedScmPeople(suppression, List.of(wakeUps::incrementAndGet));
        var roster = new TransactionTemplate(transactions);
        var profile = new TransactionTemplate(transactions);
        profile.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        roster.executeWithoutResult(status -> {
            assertThat(erased.erased(provider, nativeId())).isFalse();
            profile.executeWithoutResult(
                    nested -> assertThat(erased.erased(provider, nativeId())).isFalse());
            assertThat(wakeUps).as("the inner commit wakes the sweep").hasValue(1);
            status.setRollbackOnly();
        });

        assertThat(wakeUps)
                .as("the rolled-back roster transaction wakes nothing")
                .hasValue(1);
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
    }
}
