package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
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
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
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

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private List<PersonDataCatalog> catalogs;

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
                new IdentityProvider(IdentityProviderType.GITHUB, "https://receipts.example.test"));
        users.saveAndFlush(TestUserFactory.createUser(42L, "person", provider));
        var person = accounts.saveAndFlush(new Account("Person"));
        personId = Objects.requireNonNull(person.getId());
        var link = new Identity();
        link.setAccount(person);
        link.setServerId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey("42");
        links.saveAndFlush(link);
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        adminId = Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        workspaceId = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("receipts"))
                .getId());
        // A plain store that deletes by its keys. Its predicate matches rows that appear after the admission.
        var grown = new JdbcPersonDataStore(
                namedJdbc, mapper, "grown_step", "provider_user", "t.name LIKE 'Grown %'", "id,name", "id", "");
        var slackThread = TestDataOwner.contributors(catalogs).stream()
                .filter(store -> store.store().equals("slack_thread"))
                .findFirst()
                .orElseThrow();
        erasure = service(failing("first_step", failFirst), grown, slackThread, failing("last_step", failLast));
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
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM provider_user WHERE name LIKE 'Grown %'", Long.class))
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
        new SlackThreadTestSupport(fixtureRows, WorkFixtures.active(workspaceId, ThreadEvents.THREAD))
                .seedChannel(workspaceId, "T1", "C1", "PENDING");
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
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.thread WHERE workspace_id=? AND ?=ANY(participant_account_ids)",
                        Long.class,
                        workspaceId,
                        personId))
                .isZero();
    }

    /**
     * The item text stores re-apply their redaction after their receipt (#6208). A request fails after its first pass,
     * and a write before this release's trigger restores each row's text. The Resume redacts and marks each restored
     * row of the person again, keeps each receipt, and leaves a row that names another author by now.
     */
    @Test
    void shouldRedactRestoredItemTextAgainOnAResumeAndKeepEachReceipt() {
        long person =
                Objects.requireNonNull(users.findByNativeIdAndServerId(42L, Objects.requireNonNull(provider.getId()))
                        .orElseThrow()
                        .getId());
        long other = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(43L, "other", provider))
                .getId());
        for (String table : ITEM_TEXT.keySet()) seedItemText(table, 1L, person);
        seedItemText("github.comment", 2L, person);
        var items = itemTextErasure();
        UUID id = Objects.requireNonNull(tx.execute(status -> items.preview(adminId, personId, List.of())))
                .request()
                .getId();
        resume(items, id);
        failLast.set(true);
        items.run(id);
        assertFailed(id);
        var before = receipts(id);
        assertThat(before.keySet())
                .as("every item text step ran before the failing step")
                .containsExactlyInAnyOrderElementsOf(ITEM_TEXT.keySet());
        for (String table : ITEM_TEXT.keySet()) assertItemText(table, 1L, null, null, true);
        // A release before the trigger wrote each row back; the second comment now names another author.
        for (String table : ITEM_TEXT.keySet()) restoreItemText(table, 1L, person);
        restoreItemText("github.comment", 2L, other);

        resume(items, id);
        failLast.set(false);
        items.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        for (String table : ITEM_TEXT.keySet()) {
            assertItemText(table, 1L, null, null, true);
            assertThat(receipts(id).get(table))
                    .as("the receipt of %s keeps its count and time", table)
                    .isEqualTo(before.get(table));
        }
        assertItemText("github.comment", 2L, other, "Text 2", false);
    }

    @Test
    void shouldCountOnlyNewCommentsWhenAResumeAlsoRedactsARestoredComment() {
        long person =
                Objects.requireNonNull(users.findByNativeIdAndServerId(42L, Objects.requireNonNull(provider.getId()))
                        .orElseThrow()
                        .getId());
        seedItemText("github.comment", 1L, person);
        var items = itemTextErasure();
        UUID id = Objects.requireNonNull(tx.execute(status -> items.preview(adminId, personId, List.of())))
                .request()
                .getId();
        resume(items, id);
        failLast.set(true);
        items.run(id);
        assertFailed(id);
        assertThat(receipt(id, "github.comment")).isOne();

        restoreItemText("github.comment", 1L, person);
        seedItemText("github.comment", 2L, person);
        // The trigger already redacts a new comment of a restricted author, also under the replica role.
        restoreItemText("github.comment", 2L, person);
        resume(items, id);
        failLast.set(false);
        items.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertItemText("github.comment", 1L, null, null, true);
        assertItemText("github.comment", 2L, null, null, true);
        assertThat(receipt(id, "github.comment")).isEqualTo(2);
    }

    /**
     * The first pass of an item text step erases only the frozen rows that still name the person (#6208). A row that a
     * sync gave another author after the selection keeps that author's text, and the receipt counts what the step
     * erased.
     */
    @Test
    void shouldKeepTheTextOfAFrozenRowThatASyncGaveAnotherAuthorBeforeTheFirstPass() {
        long person =
                Objects.requireNonNull(users.findByNativeIdAndServerId(42L, Objects.requireNonNull(provider.getId()))
                        .orElseThrow()
                        .getId());
        long other = Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(43L, "other", provider))
                .getId());
        seedItemText("github.comment", 1L, person);
        seedItemText("github.comment", 2L, person);
        var items = itemTextErasure();
        UUID id = Objects.requireNonNull(tx.execute(status -> items.preview(adminId, personId, List.of())))
                .request()
                .getId();
        resume(items, id);
        tx.executeWithoutResult(
                status -> fixtureRows.update("UPDATE github.comment SET author_id = ? WHERE id = 2", other));

        items.run(id);

        assertThat(requests.findById(id).orElseThrow().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertItemText("github.comment", 1L, null, null, true);
        assertItemText("github.comment", 2L, other, "Text 2", false);
        assertThat(Objects.requireNonNull(receipts(id).get("github.comment")).count())
                .isOne();
    }

    /** The author and text column of each item text table, keyed by its store. */
    private static final Map<String, String[]> ITEM_TEXT = Map.of(
            "github.issue", new String[] {"author_id", "body"},
            "github.pull_request", new String[] {"author_id", "body"},
            "github.milestone", new String[] {"creator_id", "description"},
            "github.comment", new String[] {"author_id", "body"},
            "github.review", new String[] {"author_id", "body"},
            "github.review_comment", new String[] {"author_id", "body"});

    /** One row under the replica role, so foreign keys are not checked. */
    private void seedItemText(String table, long id, long author) {
        String[] columns = Objects.requireNonNull(ITEM_TEXT.get(table));
        var row = new HashMap<String, Object>(
                Map.of("id", id, "native_id", id, "server_id", Objects.requireNonNull(provider.getId())));
        row.put(columns[0], author);
        row.put(columns[1], "Text " + id);
        if (Set.of("github.issue", "github.pull_request", "github.milestone").contains(table)) {
            // An issue and a pull request of one repository share no number.
            row.put("number", (int) id + (table.equals("github.pull_request") ? 100 : 0));
            row.put("title", "Text " + id);
            row.put("state", "OPEN");
        }
        if (table.equals("github.comment")) row.put("issue_id", id);
        if (table.equals("github.review")) row.put("state", "COMMENTED");
        tx.executeWithoutResult(status -> {
            fixtureRows.execute("SET LOCAL session_replication_role = 'replica'");
            new SchemaRowSeeder(fixtureRows).insert(table, row);
        });
    }

    /**
     * Writes the row back as a release before the item text trigger could: author, text and no mark. Only the schema
     * owner can disable the trigger. One transaction holds all three statements, so the disabled state never commits.
     */
    private void restoreItemText(String table, long id, long author) {
        String[] columns = Objects.requireNonNull(ITEM_TEXT.get(table));
        String trigger = "trg_" + table.substring("github.".length()) + "_keeps_authored_text_erased";
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var ownerTx =
                new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        ownerTx.executeWithoutResult(status -> {
            owner.execute("ALTER TABLE " + table + " DISABLE TRIGGER " + trigger);
            owner.update(
                    "UPDATE " + table + " SET " + columns[0] + " = ?, " + columns[1]
                            + " = ?, authored_text_erased = false WHERE id = ?",
                    author,
                    "Text " + id,
                    id);
            owner.execute("ALTER TABLE " + table + " ENABLE ALWAYS TRIGGER " + trigger);
        });
        assertItemText(table, id, author, "Text " + id, false);
        assertThat(fixtureRows.queryForObject(
                        "SELECT tgenabled::text FROM pg_trigger WHERE tgrelid = ?::regclass AND tgname = ?",
                        String.class,
                        table,
                        trigger))
                .as("%s fires always again", trigger)
                .isEqualTo("A");
    }

    private void assertItemText(String table, long id, @Nullable Long author, @Nullable String text, boolean marked) {
        String[] columns = Objects.requireNonNull(ITEM_TEXT.get(table));
        assertThat(fixtureRows.queryForMap(
                        "SELECT " + columns[0] + " AS author, " + columns[1] + " AS text, authored_text_erased FROM "
                                + table + " WHERE id = ?",
                        id))
                .as("%s %s", table, id)
                .containsEntry("author", author)
                .containsEntry("text", text)
                .containsEntry("authored_text_erased", marked);
    }

    private UUID admit() {
        UUID id = Objects.requireNonNull(tx.execute(status -> erasure.preview(adminId, personId, List.of())))
                .request()
                .getId();
        resume(id);
        return id;
    }

    private void resume(UUID id) {
        resume(erasure, id);
    }

    /** Admits or resumes the request. A request is frozen with the stores of the service that previewed it. */
    private void resume(PersonDataService service, UUID id) {
        tx.executeWithoutResult(status -> service.requestErasure(id, adminId, true, false));
    }

    /** The last step runs after the item text stores. */
    private PersonDataService itemTextErasure() {
        return service(Stream.concat(
                        TestDataOwner.contributors(catalogs).stream()
                                .filter(store -> ITEM_TEXT.containsKey(store.store())),
                        Stream.of(failing("last_step", failLast)))
                .toArray(PersonDataContributor[]::new));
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
            fixtureRows.update("UPDATE provider_user SET name=? WHERE id=?", "Grown " + nativeId, user.getId());
        });
    }

    private void thread(String ts) {
        var thread = WorkFixtures.supply(
                workspaceId,
                WorkFixtures.active(workspaceId, ThreadEvents.THREAD),
                ThreadEvents.THREAD,
                SlackThreadRemoval.place("T1", "C1", ts),
                null);
        fixtureRows.update("""
                INSERT INTO slack.thread (workspace_id, connection_id, item_id, slack_team_id, slack_channel_id, slack_thread_ts,
                    first_ts, last_ts, message_count, participant_account_ids)
                VALUES (?, ?, ?, 'T1', 'C1', ?, ?, ?, 0, ARRAY[?]::bigint[])
                """, workspaceId, thread.connectionId(), thread.itemId(), ts, ts, ts, personId);
    }

    /** A live step that fails while its switch is on, so a pass stops before or after the stores under test. */
    private static PersonDataContributor failing(String name, AtomicBoolean fail) {
        return new PersonDataCatalog.Store() {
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
        };
    }

    private PersonDataService service(PersonDataContributor... stores) {
        return new PersonDataService(
                new PersonDataScopeResolver(resolver, TestDataOwner.registry(), new OwnerScope(jdbc)),
                TestDataOwner.registry(stores),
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
                mock(TextErasure.class));
    }
}
