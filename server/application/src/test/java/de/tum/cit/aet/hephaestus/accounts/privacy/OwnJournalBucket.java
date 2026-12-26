package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Optional;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A journal bucket for the running test only. The shared application has none, so no test beside it waits for a copy.
 * A test must not call {@link PrivacyJournalShipping#retry()} with it, which ships the facts of every test.
 */
final class OwnJournalBucket {

    private OwnJournalBucket() {}

    /** The mock that stands for the bucket. It stores nothing until the test says so. */
    static PrivacyJournalObjectStore configure(ApplicationContext beans) {
        var bucket = mock(PrivacyJournalObjectStore.class);
        var shipping = new PrivacyJournalShipping(
                beans.getBean(JdbcTemplate.class),
                beans.getBean(ObjectMapper.class),
                Optional.of(bucket),
                new SimpleMeterRegistry());
        // Initialized as a bean, it confirms a copy outside the caller's transaction, as in the product.
        OwnDoubles.use(beans.getBean(PrivacyJournalShipping.class), (PrivacyJournalShipping)
                beans.getAutowireCapableBeanFactory().initializeBean(shipping, "ownJournalShipping"));
        return bucket;
    }
}
