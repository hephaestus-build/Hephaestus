package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventPersonDataCatalog;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** The product's restricted-identity sweep over one erased person: the erased people of other tests keep their rows. */
public final class RestrictedSweeps {
    private static final ReentrantLock PASSES = new ReentrantLock();

    private RestrictedSweeps() {}

    public static ScmRestrictedIdentitySweep of(ApplicationContext beans, long provider, String subject) {
        return of(beans, provider, subject, new SimpleMeterRegistry(), Clock.systemUTC());
    }

    public static ScmRestrictedIdentitySweep of(
            ApplicationContext beans, long provider, String subject, MeterRegistry meters, Clock clock) {
        var requests = beans.getBean(ErasureRequestRows.class);
        var ofThePerson = new ErasureRequestRows() {
            @Override
            public List<PersonIdentity> erasedWithoutTeam() {
                return requests.erasedWithoutTeam().stream()
                        .filter(erased -> erased.providerId() == provider
                                && erased.subject().equals(subject))
                        .toList();
            }

            @Override
            public Held held(PersonIdentity identity) {
                return requests.held(identity);
            }
        };
        return new ScmRestrictedIdentitySweep(
                beans.getBean(JdbcTemplate.class),
                beans.getBean(ScmPersonDataCatalog.class),
                beans.getBean(ItemEventPersonDataCatalog.class),
                ofThePerson,
                beans.getBean(PlatformTransactionManager.class),
                meters,
                clock);
    }

    /**
     * Keeps the sweep of each application in this JVM between two passes, for a test that reads what an unfinished
     * erasure left. The applications share one database, so the sweep of any of them would remove it. The thread that
     * asks closes it.
     */
    public static Pause pause() {
        PASSES.lock();
        return new Pause();
    }

    /** No application's sweep runs a pass until {@link #close}. */
    public static final class Pause implements AutoCloseable {
        private Pause() {}

        @Override
        public void close() {
            PASSES.unlock();
        }
    }

    /** Gives the sweep of each application the one lock that {@link #pause} takes. */
    public static final class OneLock implements BeanPostProcessor {
        @Override
        public Object postProcessBeforeInitialization(Object bean, String name) {
            if (bean instanceof ScmRestrictedIdentitySweep) ReflectionTestUtils.setField(bean, "passes", PASSES);
            return bean;
        }
    }
}
