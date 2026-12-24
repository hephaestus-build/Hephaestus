package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.LiveJdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.LoggedEvents;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.privacy.RestrictedSweeps;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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

/**
 * An erasure and the store inventory of the server that runs it (#5459). Two services share one database and differ only
 * in their inventory: the older one lacks the live store {@code avatar_step} that the newer one adds. A request frozen
 * before the upgrade finishes on the newer server. A server fails a request that names a store or a receipt that it does
 * not know: a release that adds a store is a stopped upgrade, so this happens only after a downgrade.
 */
class PersonDataStoreInventoryIntegrationTest extends BaseIntegrationTest {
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

    @Autowired
    private IdentityRepository links;

    private List<PersonDataContributor> contributors = List.of();
    private PersonDataContributor link;
    private PersonDataService older;
    private PersonDataService newer;
    private TransactionTemplate tx;
    private IdentityProvider provider;
    private User target;
    private long adminId;
    private RestrictedSweeps.Pause sweep;

    @BeforeEach
    void setUp() {
        // The sweep removes the profile of an erased person at once, also while the erasure is unfinished.
        sweep = RestrictedSweeps.pause(beans);
        provider = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITLAB, "https://" + Unique.name("rolling") + ".example.test");
        target = users.saveAndFlush(TestUserFactory.createUser(42L, "target", provider));
        jdbc.update(
                "UPDATE \"user\" SET name='Target profile', avatar_url='https://avatar.example.test/42' WHERE id=?",
                target.getId());
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        adminId = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var profile = new JdbcPersonDataStore(
                namedJdbc, mapper, "profile_step", "user", "t.id = ANY(:users)", "id,name", "id", "name=NULL", 0);
        var avatar = new LiveJdbcPersonDataStore(
                namedJdbc,
                mapper,
                "avatar_step",
                "user",
                "t.id = ANY(:users)",
                "id,avatar_url",
                "id",
                "avatar_url=NULL",
                1);
        contributors = List.of(profile, avatar);
        link = new JdbcPersonDataStore(
                namedJdbc, mapper, "link_step", "user", "t.id = ANY(:users)", "id,html_url", "id", "html_url=NULL", 2);
        older = service(new OlderCatalog(List.of(profile)), new SimpleMeterRegistry());
        newer = service(new NewerCatalog(contributors), new SimpleMeterRegistry());
        tx = new TransactionTemplate(transactions);
    }

    @AfterEach
    void resumeTheSweep() {
        sweep.close();
    }

    @Test
    void shouldFailARequestThatNamesAStoreThisServerDoesNotKnow() {
        UUID id = admit(newer);

        ErasureFixtures.run(older, id);

        assertFailed(id);
        assertThat(profileName()).as("no store is erased").isEqualTo("Target profile");
    }

    /** A receipt of an unknown store appears between two store steps: the next step refuses to run. */
    @Test
    void shouldFailWhenAReceiptOfAnUnknownStoreAppearsBeforeAStoreStep() {
        UUID id = admit(newer);
        var pass = serviceWithGhostReceiptAfter(id, "profile_step");

        ErasureFixtures.run(pass, id);

        assertFailed(id);
        assertThat(profileName()).as("the first store is erased").isNull();
        assertThat(avatar()).as("the second store is not").isEqualTo("https://avatar.example.test/42");
    }

    /** A receipt of an unknown store appears after the last store step: the request does not complete. */
    @Test
    void shouldFailWhenAReceiptOfAnUnknownStoreAppearsBeforeCompletion() {
        UUID id = admit(newer);
        var pass = serviceWithGhostReceiptAfter(id, "avatar_step");

        ErasureFixtures.run(pass, id);

        assertFailed(id);
        assertThat(profileName()).isNull();
        assertThat(avatar()).isNull();
    }

    /**
     * A request frozen before an upgrade that registers a store whose selection must stay unchanged has no keys for it.
     * The pass stops with SELECTION_INCOMPLETE and names the store, and Resume selects its rows (#5258).
     */
    @Test
    void shouldStopForAStoreRegisteredAfterTheAdmissionAndFinishOnResume() throws Exception {
        jdbc.update("UPDATE \"user\" SET html_url='https://profile.example.test/42' WHERE id=?", target.getId());
        UUID id = admit(newer);
        var latest = service(
                new LatestCatalog(List.of(contributors.get(0), contributors.get(1), link)), new SimpleMeterRegistry());

        var failures = LoggedEvents.during(
                PersonDataService.class, "person_data.erasure.failed", () -> ErasureFixtures.run(latest, id));

        var stopped = requests.findById(id).orElseThrow();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo("SELECTION_INCOMPLETE");
        assertThat(failures)
                .filteredOn(event -> id.equals(event.get("person_data.request.id")))
                .singleElement()
                .satisfies(event -> assertThat(event).containsEntry("person_data.store", "link_step"));
        assertThat(profileName()).as("no store is erased").isEqualTo("Target profile");

        tx.executeWithoutResult(status -> latest.requestErasure(id, adminId, true, false));
        ErasureFixtures.run(latest, id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(profileName()).isNull();
        assertThat(jdbc.queryForObject("SELECT html_url FROM \"user\" WHERE id=?", String.class, target.getId()))
                .isNull();
    }

    @Test
    void shouldEraseALiveStoreThatAnOlderRequestLacks() {
        UUID id = admit(older);

        ErasureFixtures.run(newer, id);

        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(request.getFailureCode()).isNull();
        assertThat(profileName()).isNull();
        assertThat(avatar()).isNull();
    }

    /**
     * A live store takes an empty selection for a request frozen before it existed. Its erasure still deletes every row
     * that matches the person when its step runs, so a row written after the freeze goes too.
     */
    @Test
    void shouldEraseARowOfANewLiveStoreThatAppearedAfterTheFreeze() {
        UUID id = admit(older);
        jdbc.update("UPDATE \"user\" SET avatar_url='https://avatar.example.test/late' WHERE id=?", target.getId());

        ErasureFixtures.run(newer, id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(avatar()).isNull();
    }

    /** Once the erasure is requested, the write fence refuses every new write for the person, also into a new store. */
    @Test
    void shouldRefuseAWriteForThePersonOnceTheErasureIsRequested() {
        var account = accounts.saveAndFlush(new Account("Person with an account"));
        long accountId = Objects.requireNonNull(account.getId());
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey("42");
        links.saveAndFlush(link);
        Boolean heldBefore = tx.execute(status -> fence.holdForAccountWrite(accountId));
        assertThat(heldBefore).isTrue();
        UUID id = Objects.requireNonNull(tx.execute(status -> older.preview(adminId, accountId, List.of())))
                .request()
                .getId();
        tx.executeWithoutResult(status -> older.requestErasure(id, adminId, true, false));

        Boolean accountHeld = tx.execute(status -> fence.holdForAccountWrite(accountId));
        Boolean identityHeld = tx.execute(status ->
                fence.holdForWrite(List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null))));
        assertThat(accountHeld).isFalse();
        assertThat(identityHeld).isFalse();
        ErasureFixtures.run(newer, id);
        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    @Test
    void shouldRefuseOnAnOlderServerAPreviewThatANewerServerMade() {
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        UUID id = Objects.requireNonNull(tx.execute(status -> newer.preview(adminId, null, identities)))
                .request()
                .getId();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> older.requestErasure(id, adminId, true, false)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Create a new preview");
        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.PREVIEW);
    }

    private UUID admit(PersonDataService by) {
        return admit(by, by);
    }

    /** One replica makes the preview, and another confirms it: a load balancer may send them to either release. */
    private UUID admit(PersonDataService previewer, PersonDataService confirmer) {
        var identities = List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), "42", null));
        UUID id = Objects.requireNonNull(tx.execute(status -> previewer.preview(adminId, null, identities)))
                .request()
                .getId();
        tx.executeWithoutResult(status -> confirmer.requestErasure(id, adminId, true, false));
        return id;
    }

    private void assertFailed(UUID id) {
        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(request.getFailureCode()).isEqualTo("STORE_ERASURE_FAILED");
    }

    /**
     * The newer service, whose journal check after the given store's step commits a receipt of a store that it does not
     * know, as a server of another release could.
     */
    private PersonDataService serviceWithGhostReceiptAfter(UUID id, String step) {
        var shipping = mock(PrivacyJournalShipping.class);
        when(shipping.erasurePending(id)).thenAnswer(invocation -> {
            jdbc.update(
                    "UPDATE person_data_request SET completed_json=(completed_json::jsonb || CAST(? AS jsonb))::text"
                            + " WHERE id=? AND jsonb_exists(completed_json::jsonb, ?)",
                    mapper.writeValueAsString(Map.of(
                            "ghost_step",
                            new PersonDataStoreReceipt(1, Instant.parse("2026-11-30T00:00:00Z"), adminId))),
                    id,
                    step);
            return false;
        });
        return service(new NewerCatalog(contributors), new SimpleMeterRegistry(), shipping);
    }

    private PersonDataService service(PersonDataCatalog catalog, SimpleMeterRegistry meters) {
        return service(catalog, meters, mock(PrivacyJournalShipping.class));
    }

    private PersonDataService service(
            PersonDataCatalog catalog, SimpleMeterRegistry meters, PrivacyJournalShipping shipping) {
        List<PersonDataCatalog> catalogs = List.of(catalog);
        return new PersonDataService(
                new PersonDataScopeResolver(resolver, List.of(), new OwnerScope(jdbc)),
                new PersonDataRegistry(catalogs),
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
                meters,
                mock(PrivacyJournal.class),
                shipping,
                replyDeletions);
    }

    private @Nullable String profileName() {
        return jdbc.queryForObject("SELECT name FROM \"user\" WHERE id=?", String.class, target.getId());
    }

    private @Nullable String avatar() {
        return jdbc.queryForObject("SELECT avatar_url FROM \"user\" WHERE id=?", String.class, target.getId());
    }

    /** The inventory of the release before the one that adds {@code avatar_step}. */
    @PersonDataStores({"profile_step"})
    private record OlderCatalog(List<PersonDataContributor> contributors) implements PersonDataCatalog {}

    /** The inventory of the release that adds the live store {@code avatar_step}. */
    @PersonDataStores({"profile_step", "avatar_step"})
    private record NewerCatalog(List<PersonDataContributor> contributors) implements PersonDataCatalog {}

    /** The inventory of the release that adds {@code link_step}, whose selection must stay unchanged. */
    @PersonDataStores({"profile_step", "avatar_step", "link_step"})
    private record LatestCatalog(List<PersonDataContributor> contributors) implements PersonDataCatalog {}
}
