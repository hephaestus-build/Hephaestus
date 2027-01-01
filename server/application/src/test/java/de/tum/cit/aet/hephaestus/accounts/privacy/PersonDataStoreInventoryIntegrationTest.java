package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.AccountDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.IdentityRestrictionService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataErasureHold;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataReplyDeletions;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequestRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataScopeResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.PostgresPersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * An erasure and the store inventory of the server that runs it (#5459). The services share one database and differ only
 * in their inventory: each later one adds a store. A request frozen before the upgrade finishes on the newer server. A
 * server fails a request that names a store or a receipt that it does not know: a release that adds a store is a stopped
 * upgrade, so this happens only after a downgrade.
 */
class PersonDataStoreInventoryIntegrationTest extends BaseIntegrationTest {
    private static final ExternalDelivery COPY = new ExternalDelivery(0, "note-42");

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

    @Autowired
    private IdentityRepository links;

    private List<PersonDataContributor> contributors = List.of();
    private PersonDataContributor link;
    private PersonDataService older;
    private PersonDataService newer;
    private TransactionTemplate tx;
    private IdentityProvider provider;
    private ProviderUser target;
    private long adminId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://rolling.example.test"));
        target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        fixtureRows.update(
                "UPDATE provider_user SET name='Target profile', avatar_url='https://avatar.example.test/42' WHERE id=?",
                target.getId());
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        adminId = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var profile = new JdbcPersonDataStore(
                namedJdbc,
                mapper,
                "profile_step",
                "provider_user",
                "t.id = ANY(:users) AND t.name IS NOT NULL",
                "id,name",
                "id",
                "name=NULL");
        var avatar = new LiveJdbcPersonDataStore(
                namedJdbc,
                mapper,
                "avatar_step",
                "provider_user",
                "t.id = ANY(:users) AND t.avatar_url IS NOT NULL",
                "id,avatar_url",
                "id",
                "avatar_url=NULL");
        contributors = List.of(profile, avatar);
        link = new JdbcPersonDataStore(
                namedJdbc,
                mapper,
                "link_step",
                "provider_user",
                "t.id = ANY(:users) AND t.html_url IS NOT NULL",
                "id,html_url",
                "id",
                "html_url=NULL");
        older = service(List.of(profile), new SimpleMeterRegistry());
        newer = service(contributors, new SimpleMeterRegistry());
        tx = new TransactionTemplate(transactions);
    }

    @Test
    void shouldFailARequestThatNamesAStoreThisServerDoesNotKnow() {
        UUID id = admit(newer);

        older.run(id);

        assertFailed(id);
        assertThat(profileName()).as("no store is erased").isEqualTo("Target profile");
    }

    /** A receipt of an unknown store appears between two store steps: the next step refuses to run. */
    @Test
    void shouldFailWhenAReceiptOfAnUnknownStoreAppearsBeforeAStoreStep() {
        UUID id = admit(newer);
        var pass = serviceWithGhostReceiptAt(id, 3);

        pass.run(id);

        assertFailed(id);
        assertThat(profileName()).as("the first store is erased").isNull();
        assertThat(avatar()).as("the second store is not").isEqualTo("https://avatar.example.test/42");
    }

    /** A receipt of an unknown store appears after the last store step: the request does not complete. */
    @Test
    void shouldFailWhenAReceiptOfAnUnknownStoreAppearsBeforeCompletion() {
        UUID id = admit(newer);
        var pass = serviceWithGhostReceiptAt(id, 4);

        pass.run(id);

        assertFailed(id);
        assertThat(profileName()).isNull();
        assertThat(avatar()).isNull();
    }

    /**
     * A request frozen before an upgrade has no keys of a store that the upgrade registers, whether the store is live or
     * its selection must stay unchanged. The pass selects their rows, also when it selected again before the upgrade.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheStoresThatWereRegisteredAfterTheAdmission(boolean selectedAgain) {
        storeLink();
        UUID id = admit(older);
        if (selectedAgain) selectedAgain(id);

        latest(link).run(id);

        assertThat(receipts(id))
                .allSatisfy((store, receipt) ->
                        assertThat(receipt.count()).as(store).isOne())
                .containsOnlyKeys("profile_step", "avatar_step", "link_step");
        assertThat(profileName()).isNull();
        assertThat(avatar()).isNull();
        assertThat(profileLink()).isNull();
    }

    @Test
    void shouldKeepTheReceiptsOfEarlierStoresWhenAStoreWasRegisteredSince() {
        storeLink();
        UUID id = admit(older);
        selectedAgain(id);
        var receipt = new PersonDataStoreReceipt(1, Instant.parse("2026-11-30T00:00:00Z"), adminId);
        fixtureRows.update("UPDATE provider_user SET name=NULL WHERE id=?", target.getId());
        fixtureRows.update(
                "UPDATE person_data_request SET completed_json=? WHERE id=?",
                mapper.writeValueAsString(Map.of("profile_step", receipt)),
                id);

        latest(link).run(id);

        assertThat(receipts(id))
                .containsEntry("profile_step", receipt)
                .containsOnlyKeys("profile_step", "avatar_step", "link_step");
        assertThat(profileLink()).isNull();
    }

    /** No confirmation covers a copy that only the new store lists, so an administrator must remove it first. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopForACopyThatOnlyAStoreRegisteredAfterTheAdmissionLists(boolean selectedAgain) {
        storeLink();
        UUID id = admit(older);
        if (selectedAgain) selectedAgain(id);
        var latest = latest(listing(link));

        latest.run(id);

        var stopped = requests.findById(id).orElseThrow();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(latest.get(id).externalDeliveries()).containsExactly(COPY);
        assertThat(profileName()).as("no store is erased").isEqualTo("Target profile");

        tx.executeWithoutResult(status -> latest.requestErasure(id, adminId, true, false));
        latest.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(profileLink()).isNull();
    }

    @Test
    void shouldNotStopAgainForAConfirmedCopyWhenAStoreWasRegisteredSince() {
        var profile = listing(contributors.getFirst());
        UUID id = admit(service(List.of(profile), new SimpleMeterRegistry()));
        selectedAgain(id);

        service(List.of(profile, contributors.getLast()), new SimpleMeterRegistry())
                .run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** The alert for a stuck erasure counts from the start of the wait. */
    @Test
    void shouldKeepTheStartOfAWaitWhenAStoreWasRegisteredSince() {
        UUID id = admit(older);
        selectedAgain(id);
        var start = Instant.parse("2026-11-30T00:00:00Z");
        fixtureRows.update(
                "UPDATE person_data_request SET waiting_for='SLACK_REPLY_DELETION', waiting_since=? WHERE id=?",
                Timestamp.from(start),
                id);
        var unavailable = mock(PersonDataCatalog.Store.class, delegatesTo(link));
        doThrow(new TransientDataAccessResourceException("The database is away for a moment"))
                .when(unavailable)
                .erase(any(), any());

        latest(unavailable).run(id);

        var retried = requests.findById(id).orElseThrow();
        assertThat(retried.getFailureCode()).isEqualTo("STORE_ERASURE_RETRY_PENDING");
        assertThat(retried.getWaitingSince()).isEqualTo(start);
    }

    /** Once the erasure is requested, the write fence refuses every new write for the person, also into a new store. */
    @Test
    void shouldRefuseAWriteForThePersonOnceTheErasureIsRequested() {
        var account = accounts.saveAndFlush(new Account("Person with an account"));
        long accountId = Objects.requireNonNull(account.getId());
        var link = new Identity();
        link.setAccount(account);
        link.setServerId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey("42");
        links.saveAndFlush(link);
        Boolean heldBefore = tx.execute(status -> removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT));
        assertThat(heldBefore).isTrue();
        UUID id = Objects.requireNonNull(tx.execute(status -> older.preview(adminId, accountId, List.of())))
                .request()
                .getId();
        tx.executeWithoutResult(status -> older.requestErasure(id, adminId, true, false));

        Boolean accountHeld = tx.execute(status -> removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT));
        Boolean identityHeld = tx.execute(status -> removals.holdForWrite(
                List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null))));
        assertThat(accountHeld).isFalse();
        assertThat(identityHeld).isFalse();
        newer.run(id);
        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    /** A preview counts and lists the rows of its own release's stores, so no other inventory can confirm it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefuseAPreviewOfAnotherInventory(boolean upgraded) {
        var previewer = upgraded ? older : newer;
        var confirmer = upgraded ? newer : older;
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        UUID id = Objects.requireNonNull(tx.execute(status -> previewer.preview(adminId, null, identities)))
                .request()
                .getId();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> confirmer.requestErasure(id, adminId, true, false)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Create a new preview");
        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
    }

    private UUID admit(PersonDataService by) {
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        UUID id = Objects.requireNonNull(tx.execute(status -> by.preview(adminId, null, identities)))
                .request()
                .getId();
        tx.executeWithoutResult(status -> by.requestErasure(id, adminId, true, false));
        return id;
    }

    /** The request as a pass leaves it once it selected the person's data again. */
    private void selectedAgain(UUID id) {
        fixtureRows.update(
                "UPDATE person_data_request SET selected_again_at=now(), listed_copies_json=NULL WHERE id=?", id);
    }

    private PersonDataService latest(PersonDataContributor link) {
        return service(List.of(contributors.getFirst(), contributors.getLast(), link), new SimpleMeterRegistry());
    }

    /** The store, whose rows also name a copy outside Hephaestus. */
    private static PersonDataContributor listing(PersonDataContributor store) {
        var listing = mock(PersonDataCatalog.Store.class, delegatesTo(store));
        doAnswer(call -> call.<PersonDataSelection>getArgument(0).rows().isEmpty() ? List.of() : List.of(COPY))
                .when(listing)
                .externalDeliveries(any());
        return listing;
    }

    /** The receipts of a request that must be complete. */
    private Map<String, PersonDataStoreReceipt> receipts(UUID id) {
        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState())
                .as("erasure failure: %s", request.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        return PersonDataStoreReceipt.read(mapper, request.getCompletedJson());
    }

    private void assertFailed(UUID id) {
        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(request.getFailureCode()).isEqualTo("STORE_ERASURE_FAILED");
    }

    /**
     * The newer service, whose {@code call}-th journal check, the one after the store steps before it, commits a receipt
     * of a store that it does not know, as a server of another release could.
     */
    private PersonDataService serviceWithGhostReceiptAt(UUID id, int call) {
        var shipping = mock(PrivacyJournalShipping.class);
        var calls = new AtomicInteger();
        when(shipping.erasurePending(id)).thenAnswer(invocation -> {
            if (calls.incrementAndGet() == call)
                fixtureRows.update(
                        "UPDATE person_data_request SET completed_json=(completed_json::jsonb || CAST(? AS jsonb))::text"
                                + " WHERE id=?",
                        mapper.writeValueAsString(Map.of(
                                "ghost_step",
                                new PersonDataStoreReceipt(1, Instant.parse("2026-11-30T00:00:00Z"), adminId))),
                        id);
            return false;
        });
        return service(contributors, new SimpleMeterRegistry(), shipping);
    }

    private PersonDataService service(List<PersonDataContributor> stores, SimpleMeterRegistry meters) {
        return service(stores, meters, mock(PrivacyJournalShipping.class));
    }

    private PersonDataService service(
            List<PersonDataContributor> stores, SimpleMeterRegistry meters, PrivacyJournalShipping shipping) {
        return new PersonDataService(
                new PersonDataScopeResolver(resolver, TestDataOwner.registry(), new OwnerScope(jdbc)),
                TestDataOwner.registry(stores.toArray(PersonDataContributor[]::new)),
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
                meters,
                mock(PrivacyJournal.class),
                shipping,
                replyDeletions,
                mock(TextErasure.class));
    }

    private @Nullable String profileName() {
        return fixtureRows.queryForObject("SELECT name FROM provider_user WHERE id=?", String.class, target.getId());
    }

    private void storeLink() {
        fixtureRows.update(
                "UPDATE provider_user SET html_url='https://profile.example.test/42' WHERE id=?", target.getId());
    }

    private @Nullable String profileLink() {
        return fixtureRows.queryForObject(
                "SELECT html_url FROM provider_user WHERE id=?", String.class, target.getId());
    }

    private @Nullable String avatar() {
        return fixtureRows.queryForObject(
                "SELECT avatar_url FROM provider_user WHERE id=?", String.class, target.getId());
    }
}
