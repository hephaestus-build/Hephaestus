package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventPersonDataCatalog;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** The product's restricted-identity sweep over one erased person: the erased people of other tests keep their rows. */
public final class RestrictedSweeps {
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
     * Keeps the application's own sweep between two passes, for a test that reads what an unfinished erasure left. The
     * thread that asks closes it.
     */
    public static Pause pause(ApplicationContext beans) {
        var passes = Objects.requireNonNull(ReentrantLock.class.cast(
                ReflectionTestUtils.getField(beans.getBean(ScmRestrictedIdentitySweep.class), "passes")));
        passes.lock();
        return new Pause(passes);
    }

    /** The application's sweep runs no pass until {@link #close}. */
    public record Pause(ReentrantLock passes) implements AutoCloseable {
        @Override
        public void close() {
            passes.unlock();
        }
    }
}
