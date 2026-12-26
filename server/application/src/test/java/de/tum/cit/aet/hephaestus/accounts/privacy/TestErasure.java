package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.SessionRevocation;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.AuthIntentCookie;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.event.AccountDeletionRequestedEvent;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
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

    /**
     * The person's login and memberships, the reviews of their work with every store that holds a part of one, and
     * these other stores, for {@link #only}.
     */
    public static String[] reviewsAnd(String... others) {
        return Stream.concat(
                        Stream.of(others),
                        Stream.of(
                                "user",
                                "identity",
                                "membership",
                                "account",
                                "agent_action",
                                "feedback_copy",
                                "feedback_copy_location",
                                "feedback_basis",
                                "feedback_decision",
                                "feedback_decision_actor",
                                "feedback",
                                "feedback_copied_identity",
                                "result_mark",
                                "result_mark_created_actor",
                                "result_mark_removed_actor",
                                "problem",
                                "problem_lineage",
                                "result",
                                "review_item_copied_identity",
                                "review_item",
                                "review",
                                "review_job",
                                "review_composition_basis",
                                "review_attempt_input",
                                "work_place_handoff",
                                "composer_transcript_part",
                                "llm_usage_event",
                                "person_evidence_copy"))
                .toArray(String[]::new);
    }

    /**
     * The product's account service whose deletion starts no erasure. The application answers {@link
     * AccountDeletionRequestedEvent} with an erasure of every store in the background, so only that event is dropped.
     * {@code AccountErasureIntegrationTest} proves that a deletion starts it.
     */
    public static AccountService accountsWhoseDeletionStartsNoErasure(ApplicationContext beans) {
        var service = new AccountService(
                beans.getBean(AccountRepository.class),
                beans.getBean(IdentityRepository.class),
                beans.getBean(SessionRevocation.class),
                beans.getBean(AuthEventLogger.class),
                event -> {
                    if (!(event instanceof AccountDeletionRequestedEvent)) beans.publishEvent(event);
                },
                beans.getBean(Clock.class),
                beans.getBean(GitProviderRegistry.class),
                beans.getBean(PrivacyJournal.class),
                beans.getBean(LoginProviderRepository.class),
                beans.getBean(AuthIntentCookie.class),
                beans.getBean(IssuedJwtRepository.class));
        // Its methods are transactional, as those of the application's bean.
        return AccountService.class.cast(beans.getAutowireCapableBeanFactory().initializeBean(service, "testAccounts"));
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
        var service = new PersonDataService(
                beans.getBean(PersonDataScopeResolver.class),
                registry,
                beans.getBean(PersonDataRequestRepository.class),
                firstLook == null ? beans.getBean(PersonDataErasureHold.class) : looking(firstLook),
                accounts,
                transactions,
                beans.getBean(ObjectMapper.class),
                beans.getBean(JdbcTemplate.class),
                beans.getBean(MeterRegistry.class),
                beans.getBean(PrivacyJournal.class),
                shipping,
                beans.getBean(PersonDataReplyDeletions.class));
        // Its methods are transactional, as those of the application's bean.
        return PersonDataService.class.cast(
                beans.getAutowireCapableBeanFactory().initializeBean(service, "testErasure"));
    }

    private PersonDataErasureHold looking(Duration look) {
        return new PersonDataErasureHold(
                beans.getBean(IdentityRestrictionService.class),
                beans.getBean(PersonRemovals.class),
                beans.getBean(PersonDataCopyFence.class),
                beans.getBean(AdministratorWorkspaceHold.class)) {
            @Override
            Duration firstLookAtOpenWrites() {
                return look;
            }
        };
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
