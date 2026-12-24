package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.LoggedEvents;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.privacy.RestrictedSweeps;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL transactions prove a store mutation and its receipt cannot commit separately. */
class PersonDataJobResumptionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext beans;

    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PersonIdentityResolver resolver;

    @Autowired
    private PersonDataRequestRepository requests;

    @Autowired
    private IdentityRestrictionService suppression;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private AccountDeletion accountDeletion;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    private RestrictedSweeps.Pause sweep;

    /** The sweep removes the profile of an erased person at once, also while the erasure is unfinished. */
    @BeforeEach
    void pauseTheSweep() {
        sweep = RestrictedSweeps.pause(beans);
    }

    @AfterEach
    void resumeTheSweep() {
        sweep.close();
    }

    @Test
    void failedStoreRollsBackAndResumeSkipsCommittedStoresWithoutRecordingContent() throws Exception {
        var provider = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITLAB, "https://" + Unique.name("resume") + ".example.test");
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var other = users.saveAndFlush(TestUserFactory.createUser(84L, "other", provider));
        jdbc.update("UPDATE \"user\" SET name='Target profile' WHERE id=?", target.getId());
        jdbc.update("UPDATE \"user\" SET name='Other profile' WHERE id=?", other.getId());

        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var preparationCalls = new AtomicInteger();
        var firstCalls = new AtomicInteger();
        var secondCalls = new AtomicInteger();
        var failOnce = new AtomicBoolean(true);
        var preferences =
                new JdbcPersonDataStore(
                        namedJdbc,
                        mapper,
                        "preferences_step",
                        "user",
                        "t.id = ANY(:users)",
                        "id,avatar_url",
                        "id",
                        "avatar_url=NULL",
                        0) {
                    @Override
                    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
                        preparationCalls.incrementAndGet();
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        firstCalls.incrementAndGet();
                        return super.erase(selection, frozenScope);
                    }
                };
        var profile =
                new JdbcPersonDataStore(
                        namedJdbc,
                        mapper,
                        "profile_step",
                        "user",
                        "t.id = ANY(:users)",
                        "id,name",
                        "id",
                        "name=NULL",
                        1) {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        secondCalls.incrementAndGet();
                        long count = super.erase(selection, frozenScope);
                        if (failOnce.getAndSet(false))
                            throw new IllegalStateException("PERSONAL-CONTENT-FAILURE-CANARY");
                        return count;
                    }
                };
        var registry = new PersonDataRegistry(List.of(new TransactionProofCatalog(List.of(preferences, profile))));
        var service = new PersonDataService(
                new PersonDataScopeResolver(resolver, List.of(), new OwnerScope(jdbc)),
                registry,
                requests,
                new PersonDataErasureHold(
                        suppression,
                        fence,
                        new PostgresPersonDataCopyFence(Objects.requireNonNull(jdbc.getDataSource()), jdbc),
                        mock(AdministratorWorkspaceHold.class)),
                accountDeletion,
                transactions,
                mapper,
                jdbc,
                new SimpleMeterRegistry(),
                mock(PrivacyJournal.class),
                mock(PrivacyJournalShipping.class),
                replyDeletions);
        var tx = new TransactionTemplate(transactions);
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        var preview = Objects.requireNonNull(tx.execute(status -> service.preview(adminId, null, identities)));
        UUID requestId = preview.request().getId();
        tx.executeWithoutResult(status -> service.requestErasure(requestId, adminId, true, false));
        var storeFailures = LoggedEvents.during(
                PersonDataService.class, "person_data.erasure.failed", () -> ErasureFixtures.run(service, requestId));

        assertThat(storeFailures)
                .filteredOn(event -> requestId.equals(event.get("person_data.request.id")))
                .singleElement()
                .satisfies(event -> assertThat(event).containsEntry("person_data.store", "profile_step"));
        var failed = requests.findById(requestId).orElseThrow();
        assertThat(failed.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(failed.getFailureCode()).isEqualTo("STORE_ERASURE_FAILED");
        assertThat(mapper.readTree(failed.getCompletedJson())
                        .path("preferences_step")
                        .path("count")
                        .asLong())
                .isEqualTo(1L);
        assertThat(mapper.readTree(failed.getCompletedJson()).has("profile_step"))
                .isFalse();
        assertThat(failed.getCompletedJson()).doesNotContain("PERSONAL-CONTENT", "Target profile");
        assertThat(preferenceCount(target.getId())).isZero();
        assertThat(profileName(target.getId())).isEqualTo("Target profile");
        assertThat(suppression.isSuppressed(provider.getId(), "42", null)).isTrue();
        assertThat(preferenceCount(other.getId())).isEqualTo(1L);
        assertThat(profileName(other.getId())).isEqualTo("Other profile");

        jdbc.update("UPDATE account SET app_role='USER' WHERE id=?", adminId);
        assertThatThrownBy(() ->
                        tx.executeWithoutResult(status -> service.requestErasure(requestId, adminId, true, false)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403");
        assertThat(requests.findById(requestId).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(preparationCalls.get()).isEqualTo(1);
        assertThat(secondCalls.get()).isEqualTo(1);
        var resumingAdministrator = new Account("Resuming administrator");
        resumingAdministrator.setAppRole(Account.AppRole.APP_ADMIN);
        long resumingId = Objects.requireNonNull(
                accounts.saveAndFlush(resumingAdministrator).getId());
        tx.executeWithoutResult(status -> service.requestErasure(requestId, resumingId, true, false));
        ErasureFixtures.run(service, requestId);
        var completed = requests.findById(requestId).orElseThrow();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(completed.getAdministratorAccountId()).isEqualTo(resumingId);
        var receipts = PersonDataStoreReceipt.read(mapper, completed.getCompletedJson());
        assertThat(Objects.requireNonNull(receipts.get("preferences_step")).administratorAccountId())
                .isEqualTo(adminId);
        assertThat(Objects.requireNonNull(receipts.get("profile_step")).administratorAccountId())
                .isEqualTo(resumingId);
        assertThat(receipts.values())
                .allSatisfy(receipt -> assertThat(receipt.completedAt()).isNotNull());
        assertThat(completed.getScopeJson()).isNull();
        assertThat(completed.getSelectionsJson()).isNull();
        assertThat(completed.getFailureCode()).isNull();
        assertThat(completed.getCompletedAt()).isNotNull();
        assertThat(mapper.readTree(completed.getCompletedJson())
                        .path("profile_step")
                        .path("count")
                        .asLong())
                .isEqualTo(1L);
        assertThat(profileName(target.getId())).isNull();
        assertThat(suppression.isSuppressed(provider.getId(), "42", null)).isTrue();
        assertThat(preferenceCount(other.getId())).isEqualTo(1L);
        assertThat(profileName(other.getId())).isEqualTo("Other profile");
        tx.executeWithoutResult(status -> service.requestErasure(requestId, adminId, true, false));
        service.run(requestId);
        assertThat(firstCalls.get()).isEqualTo(1);
        assertThat(secondCalls.get()).isEqualTo(2);
    }

    private long preferenceCount(Long userId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM \"user\" WHERE id=? AND avatar_url IS NOT NULL", Long.class, userId));
    }

    private @Nullable String profileName(Long userId) {
        return jdbc.queryForObject("SELECT name FROM \"user\" WHERE id=?", String.class, userId);
    }

    @PersonDataStores({"preferences_step", "profile_step"})
    private record TransactionProofCatalog(List<PersonDataContributor> contributors) implements PersonDataCatalog {}
}
