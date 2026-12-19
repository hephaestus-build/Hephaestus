package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A store's receipt after a Resume (#5258). A store with a receipt erased its earlier rows in the receipt's transaction,
 * so a Resume that finds new rows leaves the receipt and names only those rows. The next pass erases them, and the
 * receipt counts every row that the request erased.
 */
class PersonDataResumeReceiptIntegrationTest extends BaseIntegrationTest {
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

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PersonDataRegistry registry;

    private final AtomicBoolean failFirst = new AtomicBoolean();
    private final AtomicBoolean failLast = new AtomicBoolean();
    private PersonDataService erasure;
    private TransactionTemplate tx;
    private IdentityProvider provider;
    private long personId;
    private long adminId;
    private long workspaceId;
    private long nextUser = 5000;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        tx = new TransactionTemplate(transactions);
        provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://receipts.example.test"));
        users.saveAndFlush(TestUserFactory.createUser(42L, "person", provider));
        var person = accounts.saveAndFlush(new Account("Person"));
        personId = Objects.requireNonNull(person.getId());
        var link = new Identity();
        link.setAccount(person);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey("42");
        links.saveAndFlush(link);
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        adminId = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("receipts"))
                .getId());
        // A plain store that deletes by its keys. Its predicate matches rows that appear after the admission.
        var grown = new JdbcPersonDataStore(
                namedJdbc, mapper, "grown_step", "user", "t.name LIKE 'Grown %'", "id,name", "id", "", 1);
        var slackThread = registry.stores().stream()
                .filter(store -> store.store().equals("slack_thread"))
                .findFirst()
                .orElseThrow();
        erasure = service(new ReceiptCatalog(List.of(
                failing("first_step", -100, failFirst), grown, slackThread, failing("last_step", 100, failLast))));
    }

    /**
     * Two Resumes before the pass that erases the rows they found: the receipt counts the 40 rows of the first pass and
     * the 3 found since, each once, and they are the 43 rows deleted.
     */
    @Test
    void shouldCountEveryRowThatTheRequestErasedAfterTwoResumes() {
        grownRows(40);
        UUID id = admit();
        failLast.set(true);
        erasure.run(id);
        assertFailed(id);
        assertThat(receipt(id, "grown_step")).isEqualTo(40);

        grownRows(2);
        resume(id);
        failLast.set(false);
        failFirst.set(true);
        erasure.run(id);
        assertFailed(id);
        assertThat(receipts(id))
                .as("the store did not run again, and the Resume handed its count to the selection")
                .doesNotContainKey("grown_step");

        grownRows(1);
        resume(id);
        failFirst.set(false);
        erasure.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(receipt(id, "grown_step")).isEqualTo(43);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM \"user\" WHERE name LIKE 'Grown %'", Long.class))
                .isZero();
    }

    /** A Resume that finds no new rows leaves the store alone: its receipt keeps its count and its time. */
    @Test
    void shouldNotRunAStoreAgainWhenAResumeFindsNoNewRows() {
        grownRows(4);
        UUID id = admit();
        failLast.set(true);
        erasure.run(id);
        assertFailed(id);
        var before = receipts(id).get("grown_step");

        resume(id);
        failLast.set(false);
        erasure.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(receipts(id).get("grown_step")).isEqualTo(before);
    }

    /** A custom store, the Slack thread participation: its receipt counts each thread it changed, once. */
    @Test
    void shouldCountEachSlackThreadThatACustomStoreChanged() {
        thread("1.0");
        thread("2.0");
        UUID id = admit();
        failLast.set(true);
        erasure.run(id);
        assertFailed(id);
        assertThat(receipt(id, "slack_thread")).isEqualTo(2);

        thread("3.0");
        resume(id);
        failLast.set(false);
        erasure.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(receipt(id, "slack_thread")).isEqualTo(3);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM slack_thread WHERE workspace_id=? AND ?=ANY(participant_account_ids)",
                        Long.class,
                        workspaceId,
                        personId))
                .isZero();
    }

    private UUID admit() {
        UUID id = Objects.requireNonNull(tx.execute(status -> erasure.preview(adminId, personId, List.of())))
                .request()
                .getId();
        resume(id);
        return id;
    }

    private void resume(UUID id) {
        tx.executeWithoutResult(status -> erasure.requestErasure(id, adminId, true, false));
    }

    private void assertFailed(UUID id) {
        var request = requests.findById(id).orElseThrow();
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(request.getFailureCode()).isEqualTo("STORE_ERASURE_FAILED");
    }

    private Map<String, PersonDataStoreReceipt> receipts(UUID id) {
        return PersonDataStoreReceipt.read(
                mapper, requests.findById(id).orElseThrow().getCompletedJson());
    }

    private long receipt(UUID id, String store) {
        return Objects.requireNonNull(receipts(id).get(store)).count();
    }

    private void grownRows(int count) {
        LongStream.range(0, count).forEach(row -> {
            long nativeId = nextUser++;
            var user = users.saveAndFlush(TestUserFactory.createUser(nativeId, "grown-" + nativeId, provider));
            jdbc.update("UPDATE \"user\" SET name=? WHERE id=?", "Grown " + nativeId, user.getId());
        });
    }

    private void thread(String ts) {
        jdbc.update(
                "INSERT INTO slack_thread (workspace_id, slack_channel_id, slack_thread_ts, first_ts, last_ts,"
                        + " message_count, participant_account_ids) VALUES (?, 'C1', ?, ?, ?, 0, ARRAY[?]::bigint[])",
                workspaceId,
                ts,
                ts,
                ts,
                personId);
    }

    /** A live step that fails while its switch is on, so a pass stops before or after the stores under test. */
    private static PersonDataContributor failing(String name, int order, AtomicBoolean fail) {
        return new PersonDataContributor() {
            @Override
            public String store() {
                return name;
            }

            @Override
            public PersonDataSelection select(PersonScope person) {
                return new PersonDataSelection(List.of());
            }

            @Override
            public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
                return List.of();
            }

            @Override
            public long erase(PersonDataSelection selection, PersonScope frozenScope) {
                if (fail.get()) throw new IllegalStateException("The step is switched to fail");
                return 0;
            }

            @Override
            public boolean selectionMustStayUnchanged() {
                return false;
            }

            @Override
            public int getOrder() {
                return order;
            }
        };
    }

    private PersonDataService service(PersonDataCatalog catalog) {
        return new PersonDataService(
                new PersonDataScopeResolver(resolver, List.of(), new OwnerScope(jdbc)),
                new PersonDataRegistry(List.of(catalog)),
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
    }

    @PersonDataStores({"first_step", "grown_step", "slack_thread", "last_step"})
    private record ReceiptCatalog(List<PersonDataContributor> contributors) implements PersonDataCatalog {}
}
