package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.ObjectMapper;

/**
 * The product's {@link PersonDataService} with other stores or shorter waits than the application's own. Everything else
 * is a bean of the application.
 *
 * <p>A whole erasure reads and erases every store, more than a hundred. A test that asks about the request, a gate or a
 * wait takes only the stores that its question reaches. A request belongs to the service that previewed it, because its
 * selection must name every store of the service.
 */
public final class TestErasure {
    private final ApplicationContext beans;
    private PersonDataRegistry registry;
    private PlatformTransactionManager transactions;
    private PrivacyJournalShipping shipping;
    private AccountDeletion accounts;
    private @Nullable Duration firstLook;

    private TestErasure(ApplicationContext beans) {
        this.beans = beans;
        registry = beans.getBean(PersonDataRegistry.class);
        transactions = beans.getBean(PlatformTransactionManager.class);
        shipping = beans.getBean(PrivacyJournalShipping.class);
        accounts = beans.getBean(AccountDeletion.class);
    }

    public static TestErasure of(ApplicationContext beans) {
        return new TestErasure(beans);
    }

    /** Only these stores, in the order of the product. */
    public TestErasure only(String... names) {
        var wanted = Set.of(names);
        var chosen = registry.stores().stream()
                .filter(store -> wanted.contains(store.store()))
                .toList();
        assertThat(chosen)
                .extracting(PersonDataContributor::store)
                .as("the product has each store")
                .containsExactlyInAnyOrder(names);
        registry = new PersonDataRegistry(List.of());
        ReflectionTestUtils.setField(registry, "stores", chosen);
        return this;
    }

    /**
     * Each transaction of a pass waits this long for a lock, not as long as the application's sessions. A store that
     * prepares its erasure in a transaction of its own keeps the limit of the application.
     */
    public TestErasure lockLimit(Duration limit) {
        transactions = new LimitedLockWait(transactions, beans.getBean(JdbcTemplate.class), limit);
        return this;
    }

    /** A pass that meets an open writer ends after this time, not after {@link PersonDataOpenWrites#FIRST_LOOK}. */
    public TestErasure firstLook(Duration look) {
        firstLook = look;
        return this;
    }

    /** Another answer to whether the journal of a request is stored, for example one that stops a pass between stores. */
    TestErasure shipping(PrivacyJournalShipping shipping) {
        this.shipping = shipping;
        return this;
    }

    /** Another recipient of the marks that an erasure sets on the account. */
    TestErasure accounts(AccountDeletion accounts) {
        this.accounts = accounts;
        return this;
    }

    /** The chosen stores, for a test that builds the rest of the service itself. */
    PersonDataRegistry registry() {
        return registry;
    }

    /** The store that a pass visits first. */
    String first() {
        return registry.stores().getFirst().store();
    }

    public PersonDataService build() {
        var service =
                new PersonDataService(
                        beans.getBean(PersonDataScopeResolver.class),
                        registry,
                        beans.getBean(PersonDataRequestRepository.class),
                        beans.getBean(PersonDataErasureHold.class),
                        accounts,
                        transactions,
                        beans.getBean(ObjectMapper.class),
                        beans.getBean(JdbcTemplate.class),
                        beans.getBean(MeterRegistry.class),
                        beans.getBean(PrivacyJournal.class),
                        shipping,
                        beans.getBean(PersonDataReplyDeletions.class)) {
                    @Override
                    Duration firstLookAtOpenWrites() {
                        return firstLook == null ? super.firstLookAtOpenWrites() : firstLook;
                    }
                };
        // Its methods are transactional, as those of the application's bean.
        return PersonDataService.class.cast(
                beans.getAutowireCapableBeanFactory().initializeBean(service, "testErasure"));
    }

    private record LimitedLockWait(PlatformTransactionManager transactions, JdbcTemplate jdbc, Duration limit)
            implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(@Nullable TransactionDefinition definition) {
            var status = transactions.getTransaction(definition);
            if (status.isNewTransaction()) jdbc.execute("SET LOCAL lock_timeout = '" + limit.toMillis() + "ms'");
            return status;
        }

        @Override
        public void commit(TransactionStatus status) {
            transactions.commit(status);
        }

        @Override
        public void rollback(TransactionStatus status) {
            transactions.rollback(status);
        }
    }
}
