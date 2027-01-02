package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataErasureHold;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataReplyDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataScopeResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.PostgresPersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureNotice;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LoggedEvents;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles.ServerStopped;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** Real PostgreSQL transactions prove a store mutation and its receipt cannot commit separately. */
class PersonDataJobResumptionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataReplyDeletions replyDeletions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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
    private PersonRemovals removals;

    @Autowired
    private AccountDeletion accountDeletion;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Test
    void failedStoreRollsBackAndResumeSkipsCommittedStoresWithoutRecordingContent() throws Exception {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://resume.example.test"));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        var other = users.saveAndFlush(TestUserFactory.createUser(84L, "other", provider));
        fixtureRows.update("UPDATE provider_user SET name='Target profile' WHERE id=?", target.getId());
        fixtureRows.update("UPDATE provider_user SET name='Other profile' WHERE id=?", other.getId());

        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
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
                        "provider_user",
                        "t.id = ANY(:users) AND t.avatar_url IS NOT NULL",
                        "id,avatar_url",
                        "id",
                        "avatar_url=NULL") {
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
                        "provider_user",
                        "t.id = ANY(:users) AND t.name IS NOT NULL",
                        "id,name",
                        "id",
                        "name=NULL") {
                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        secondCalls.incrementAndGet();
                        long count = super.erase(selection, frozenScope);
                        if (failOnce.getAndSet(false))
                            throw new IllegalStateException("PERSONAL-CONTENT-FAILURE-CANARY");
                        return count;
                    }
                };
        var registry = TestDataOwner.registry(preferences, profile);
        var service = service(registry);
        var tx = new TransactionTemplate(transactions);
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        var preview = Objects.requireNonNull(tx.execute(status -> service.preview(adminId, null, identities)));
        UUID requestId = preview.request().getId();
        tx.executeWithoutResult(status -> service.requestErasure(requestId, adminId, true, false));
        var storeFailure = LoggedEvents.during(
                PersonDataService.class, "person_data.erasure.failed", () -> service.run(requestId));

        assertThat(storeFailure)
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
        assertThat(removals.isRemoved(provider.getId(), "42", null)).isTrue();
        assertThat(preferenceCount(other.getId())).isEqualTo(1L);
        assertThat(profileName(other.getId())).isEqualTo("Other profile");

        fixtureRows.update("UPDATE account SET organization_admin=false WHERE id=?", adminId);
        assertThatThrownBy(() ->
                        tx.executeWithoutResult(status -> service.requestErasure(requestId, adminId, true, false)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("403");
        assertThat(requests.findById(requestId).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(preparationCalls.get()).isEqualTo(1);
        assertThat(secondCalls.get()).isEqualTo(1);
        var resumingAdministrator = new Account("Resuming administrator");
        resumingAdministrator.setOrganizationAdmin(true);
        long resumingId = Objects.requireNonNull(
                accounts.saveAndFlush(resumingAdministrator).getId());
        tx.executeWithoutResult(status -> service.requestErasure(requestId, resumingId, true, false));
        service.run(requestId);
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
        assertThat(removals.isRemoved(provider.getId(), "42", null)).isTrue();
        assertThat(preferenceCount(other.getId())).isEqualTo(1L);
        assertThat(profileName(other.getId())).isEqualTo("Other profile");
        tx.executeWithoutResult(status -> service.requestErasure(requestId, adminId, true, false));
        service.run(requestId);
        assertThat(firstCalls.get()).isEqualTo(1);
        assertThat(secondCalls.get()).isEqualTo(2);
    }

    private enum Stop {
        BEFORE_THE_FIRST_STEP,
        IN_A_STEP,
        AFTER_THE_LAST_STEP
    }

    @ParameterizedTest
    @EnumSource
    void shouldFinishAConfirmedErasureAfterARestartWithoutAnotherConfirmation(Stop stop) {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://restart.example.test"));
        var target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        fixtureRows.update("UPDATE provider_user SET name='Target profile' WHERE id=?", target.getId());
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var stops = new AtomicBoolean(true);
        var registry = TestDataOwner.registry(
                new JdbcPersonDataStore(
                        namedJdbc,
                        mapper,
                        "preferences_step",
                        "provider_user",
                        "t.id = ANY(:users) AND t.avatar_url IS NOT NULL",
                        "id,avatar_url",
                        "id",
                        "avatar_url=NULL"),
                new JdbcPersonDataStore(
                        namedJdbc,
                        mapper,
                        "profile_step",
                        "provider_user",
                        "t.id = ANY(:users) AND t.name IS NOT NULL",
                        "id,name",
                        "id",
                        "name=NULL") {
                    @Override
                    public void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {
                        stopAt(Stop.BEFORE_THE_FIRST_STEP);
                    }

                    @Override
                    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                        long count = super.erase(selection, frozenScope);
                        stopAt(Stop.IN_A_STEP);
                        return count;
                    }

                    @Override
                    public PersonDataSelection left(PersonScope person) {
                        stopAt(Stop.AFTER_THE_LAST_STEP);
                        return super.left(person);
                    }

                    private void stopAt(Stop here) {
                        if (here == stop && stops.getAndSet(false)) throw new ServerStopped();
                    }
                });
        var stopping = service(registry);
        var tx = new TransactionTemplate(transactions);
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        UUID id = Objects.requireNonNull(tx.execute(status -> stopping.preview(adminId, null, identities)))
                .request()
                .getId();
        tx.executeWithoutResult(status -> stopping.requestErasure(id, adminId, true, false));

        assertThatThrownBy(() -> stopping.run(id)).isInstanceOf(ServerStopped.class);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        assertThat(profileName(target.getId())).isEqualTo(stop == Stop.AFTER_THE_LAST_STEP ? null : "Target profile");

        var restarted = service(registry);
        assertThat(requests.dueForErasure()).containsExactly(id);
        requests.dueForErasure().forEach(restarted::run);

        var completed = requests.findById(id).orElseThrow();
        assertThat(completed.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(completed.getAdministratorAccountId()).isEqualTo(adminId);
        assertThat(PersonDataStoreReceipt.read(mapper, completed.getCompletedJson()))
                .hasSize(2)
                .allSatisfy((store, receipt) -> assertThat(receipt.count()).isEqualTo(1L));
        assertThat(preferenceCount(target.getId())).isZero();
        assertThat(profileName(target.getId())).isNull();
        assertThat(removals.isRemoved(provider.getId(), "42", null)).isTrue();
        assertThat(requests.dueForErasure()).isEmpty();
    }

    /** The service as a server that starts on this database builds it. */
    private PersonDataService service(PersonDataRegistry registry) {
        return new PersonDataService(
                new PersonDataScopeResolver(resolver, TestDataOwner.registry(), new AccountOwnerScope(jdbc)),
                registry,
                requests,
                new PersonDataErasureHold(
                        suppression,
                        removals,
                        new PostgresPersonDataCopyFence(Objects.requireNonNull(jdbc.getDataSource()), jdbc),
                        mock(AdministratorWorkspaceHold.class)),
                accountDeletion,
                transactions,
                mapper,
                jdbc,
                new SimpleMeterRegistry(),
                mock(PrivacyJournal.class),
                mock(PrivacyJournalShipping.class),
                replyDeletions,
                mock(TextErasure.class),
                mock(ErasureNotice.class));
    }

    private long preferenceCount(Long userId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM provider_user WHERE id=? AND avatar_url IS NOT NULL", Long.class, userId));
    }

    private @Nullable String profileName(Long userId) {
        return fixtureRows.queryForObject("SELECT name FROM provider_user WHERE id=?", String.class, userId);
    }
}
