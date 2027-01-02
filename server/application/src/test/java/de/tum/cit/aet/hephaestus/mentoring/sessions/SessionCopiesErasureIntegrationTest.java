package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static de.tum.cit.aet.hephaestus.testconfig.SessionStores.REPEATED;
import static de.tum.cit.aet.hephaestus.testconfig.SessionStores.UNRELATED;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExport;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure.Reason;
import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.DuePublications;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.SessionStores;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * An erasure ends the answers of every session that can repeat the erased words, and no export gives them out before
 * that. {@link SessionStores} stands in for the runtime.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class SessionCopiesErasureIntegrationTest extends BaseIntegrationTest {
    private static final String OF_THIS_WORK = "This pull request has no limit for a retry.";
    private static final String OF_OTHER_WORK = "Your other pull request has a clear title.";
    private static final String OTHER_ITEM = "999999999";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private ExportGenerationWorker worker;

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    private OutlineDocumentErasure documents;

    @Autowired
    private OutlineDocumentRepository mirror;

    @Autowired
    private RestoredCollectionErasures collections;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private FailedEventPublications failed;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectMapper json;

    private SessionStores stores;
    private Scenario scenario;
    private long workspace;
    private long developer;
    private long colleague;
    private long elsewhere;
    private long otherWorkspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = scenario.workspace().getId();
        developer = Objects.requireNonNull(scenario.account().getId());
        colleague = Objects.requireNonNull(data.member(workspace).getId());
        var other = data.inAnotherWorkspace(scenario);
        otherWorkspace = other.workspace().getId();
        elsewhere = Objects.requireNonNull(other.account().getId());
        stores = new SessionStores(runtime, json);
    }

    /** Each of the three people heard the words, and something that no look showed. */
    private void everybodyRepeatsThem() {
        stores.saidNow(workspace, developer);
        stores.saidNow(workspace, colleague);
        stores.saidNow(otherWorkspace, elsewhere);
    }

    private void assertOnlyThisWorkspaceForgot() {
        assertThat(stores.of(workspace, developer)).containsExactly(UNRELATED);
        assertThat(stores.of(workspace, colleague)).containsExactly(UNRELATED);
        assertThat(stores.of(otherWorkspace, elsewhere)).containsExactly(REPEATED, UNRELATED);
    }

    private void eraseTheReviewedWork() {
        var item = scenario.item();
        var ids = List.of(Objects.requireNonNull(item.getId()));
        OrganizationJobs.workspace(workspace)
                .run(() -> transactions.executeWithoutResult(status ->
                        modules.forEach(module -> module.erase(workspace, item.getKind(), ids, Reason.REMOVED_HERE))));
    }

    /** The colleague is not the person whom the check is about. Their session read it as well. */
    @Test
    void shouldEndTheAnswersOfOtherPeopleThatRepeatAnErasedCheck() {
        data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        everybodyRepeatsThem();
        stores.alsoSaidOf(
                workspace,
                colleague,
                OF_THIS_WORK,
                OTHER_ITEM,
                String.valueOf(scenario.item().getId()));

        eraseTheReviewedWork();

        assertOnlyThisWorkspaceForgot();
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void shouldKeepAnAnswerWhoseLooksNameOnlyOtherWork(Source source) {
        Runnable erasure = erasureOf(source);
        everybodyRepeatsThem();
        stores.alsoSaidOf(workspace, colleague, OF_OTHER_WORK, OTHER_ITEM);

        erasure.run();

        assertThat(stores.of(workspace, colleague)).containsExactly(UNRELATED, OF_OTHER_WORK);
    }

    private enum Trace {
        SLACK_MESSAGE,
        OUTLINE_DOCUMENT
    }

    /** One text is all that the workspace has of the person. They have no account and are no member. */
    @ParameterizedTest
    @EnumSource(Trace.class)
    void shouldEndTheAnswersThatCanRepeatTheOnlyTextOfAnErasedPerson(Trace trace) {
        var person = switch (trace) {
            case SLACK_MESSAGE -> slackAuthor();
            case OUTLINE_DOCUMENT -> outlineAuthor();
        };
        everybodyRepeatsThem();
        // The erasure names where the person wrote, so an answer that rests only on other work stays.
        stores.alsoSaidOf(workspace, colleague, OF_OTHER_WORK, OTHER_ITEM);
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());

        UUID request = personData
                .preview(administratorId, null, List.of(person))
                .request()
                .getId();
        personData.requestErasure(request, administratorId, true, false);
        personData.run(request);

        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(stores.of(workspace, developer)).containsExactly(UNRELATED);
        assertThat(stores.of(workspace, colleague)).containsExactly(UNRELATED, OF_OTHER_WORK);
        assertThat(stores.of(otherWorkspace, elsewhere)).containsExactly(REPEATED, UNRELATED);
    }

    private PersonIdentity slackAuthor() {
        transactions.executeWithoutResult(status -> providers.registerSourceInstance("SLACK", "https://slack.com"));
        long slack = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseThrow()
                .getId());
        var connection = ConnectionFixtures.slack(workspace, new SlackConfig("T-LOOKS", null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long stored =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        // The seeder resolves no foreign keys.
        transactions.executeWithoutResult(status -> {
            jdbcTemplate.execute("SET LOCAL session_replication_role = 'replica'");
            var seeder = new SchemaRowSeeder(jdbcTemplate);
            // A message always has its channel, which names the server that its author is known at.
            seeder.insert(
                    "slack.channel",
                    Map.of(
                            "workspace_id", workspace,
                            "connection_id", stored,
                            "server_id", slack,
                            "slack_team_id", "T-LOOKS",
                            "slack_channel_id", "C-LOOKS"));
            seeder.insert(
                    "slack.message",
                    Map.of(
                            "workspace_id", workspace,
                            "connection_id", stored,
                            "slack_team_id", "T-LOOKS",
                            "slack_channel_id", "C-LOOKS",
                            "slack_ts", "1700000000.000100",
                            "author_slack_user_id", "U-ERASED",
                            "text", REPEATED));
        });
        // A session reads a message only through the item of its thread.
        new SlackThreadTestSupport(jdbcTemplate, stored)
                .seedThread(workspace, "C-LOOKS", "1700000000.000100", "1700000000.000100", 1, "{}");
        return new PersonIdentity(slack, "U-ERASED", "T-LOOKS");
    }

    private PersonIdentity outlineAuthor() {
        var connection = OutlineTestFixtures.connection(connections, scenario.workspace());
        var document = stored(OutlineTestFixtures.document(mirror, connection));
        document.setCreatedBySubject("erased-writer");
        OrganizationJobs.workspace(workspace).run(() -> mirror.saveAndFlush(document));
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, Objects.requireNonNull(connection.getOrigin()))
                .orElseThrow();
        return new PersonIdentity(
                Objects.requireNonNull(provider.getId()), "erased-writer", connection.getProviderAccountId());
    }

    private enum End {
        DELETED_IN_OUTLINE,
        COLLECTION_REMOVED,
        DISCONNECTED
    }

    @ParameterizedTest
    @EnumSource(End.class)
    void shouldEndTheAnswersThatRepeatADocumentWhenItGoes(End end) {
        var outline = OutlineTestFixtures.connection(connections, scenario.workspace());
        var document = stored(OutlineTestFixtures.document(mirror, outline));
        everybodyRepeatsThem();
        // A look at feedback about the document names the document, as a look at the document itself does.
        stores.alsoSaidOf(workspace, colleague, OF_THIS_WORK, String.valueOf(document.getItemId()));
        stores.alsoSaidOf(workspace, colleague, OF_OTHER_WORK, OTHER_ITEM);

        switch (end) {
            case DELETED_IN_OUTLINE ->
                OrganizationJobs.workspace(workspace)
                        .run(() -> transactions.executeWithoutResult(status ->
                                documents.deletedInOutline(workspace, Objects.requireNonNull(document.getId()))));
            case COLLECTION_REMOVED -> removeCollection(outline, document);
            case DISCONNECTED -> disconnect(outline);
        }

        assertThat(stores.of(workspace, developer)).containsExactly(UNRELATED);
        assertThat(stores.of(workspace, colleague)).containsExactly(UNRELATED, OF_OTHER_WORK);
        assertThat(stores.of(otherWorkspace, elsewhere)).containsExactly(REPEATED, UNRELATED);
    }

    @Test
    void shouldKeepTheAnswersThatRepeatADocumentThatIsTooOld() {
        var outline = OutlineTestFixtures.connection(connections, scenario.workspace());
        var document = stored(OutlineTestFixtures.document(mirror, outline));
        everybodyRepeatsThem();

        transactions.executeWithoutResult(status -> modules.forEach(module -> module.eraseDocuments(
                outline.toRef(), List.of(Objects.requireNonNull(document.getId())), Reason.TOO_OLD)));

        assertThat(stores.of(workspace, developer)).containsExactly(REPEATED, UNRELATED);
        assertThat(stores.of(workspace, colleague)).containsExactly(REPEATED, UNRELATED);
    }

    /** The backup is from before the removal, so the session has its answer again. */
    @Test
    void shouldEndTheAnswersAgainWhenARestoreBroughtThemBack() {
        var outline = OutlineTestFixtures.connection(connections, scenario.workspace());
        var document = stored(OutlineTestFixtures.document(mirror, outline));
        everybodyRepeatsThem();
        removeCollection(outline, document);
        assertOnlyThisWorkspaceForgot();
        var restored = new OutlineDocument();
        restored.setWorkspaceId(workspace);
        restored.setConnectionId(outline.getId());
        restored.setDocumentId(document.getDocumentId());
        restored.setCollectionId(document.getCollectionId());
        restored.setBodyMarkdown("The words of the document.");
        stored(restored);
        everybodyRepeatsThem();

        removeCollection(outline, document);

        assertOnlyThisWorkspaceForgot();
    }

    private enum Source {
        CHECK,
        DOCUMENT
    }

    /** The source is gone, but the runtime has not heard of it: an export is refused or leaves the words out. */
    @ParameterizedTest
    @EnumSource(Source.class)
    void shouldNotExportErasedWordsWhileTheRuntimeIsPaused(Source source) {
        Runnable erasure = erasureOf(source);
        everybodyRepeatsThem();
        assertThat(exported(developer)).contains(REPEATED, UNRELATED);
        stores.pause(true);

        erasure.run();

        assertThat(stores.of(workspace, colleague)).as("the runtime is paused").contains(REPEATED);
        assertThat(exported(developer)).doesNotContain(REPEATED);
        assertThat(exported(colleague)).doesNotContain(REPEATED);
        assertThat(exported(elsewhere)).contains(REPEATED, UNRELATED);

        stores.pause(false);
        DuePublications.age(jdbcTemplate, source == Source.CHECK ? ChecksErased.class : ItemsErased.class);
        failed.resubmit(ResubmissionOptions.defaults());

        assertOnlyThisWorkspaceForgot();
        assertThat(exported(developer)).contains(UNRELATED).doesNotContain(REPEATED);
        assertThat(exported(colleague)).contains(UNRELATED).doesNotContain(REPEATED);
    }

    /** The first page already holds the words when the erasure begins. */
    @ParameterizedTest
    @EnumSource(Source.class)
    void shouldNotExportErasedWordsWhenTheErasureCommitsBetweenTwoPages(Source source) throws Exception {
        Runnable erasure = erasureOf(source);
        everybodyRepeatsThem();
        var started = new ArrayList<CompletableFuture<Void>>();
        stores.betweenPages(() -> {
            var running = CompletableFuture.runAsync(OrganizationJobs.capture(erasure));
            started.add(running);
            // An export can also hold the erasure back until it ends.
            running.copy().completeOnTimeout(null, 3, TimeUnit.SECONDS).join();
        });

        String file = exported(colleague);

        assertThat(started).as("the erasure began during the export").hasSize(1);
        started.getFirst().get(30, TimeUnit.SECONDS);
        assertThat(file).doesNotContain(REPEATED);
    }

    private Runnable erasureOf(Source source) {
        if (source == Source.CHECK) {
            data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
            return this::eraseTheReviewedWork;
        }
        var outline = OutlineTestFixtures.connection(connections, scenario.workspace());
        var document = stored(OutlineTestFixtures.document(mirror, outline));
        return () -> removeCollection(outline, document);
    }

    /** The sync gives a document its item before a session can read it. */
    private OutlineDocument stored(OutlineDocument document) {
        document.setItemId(WorkFixtures.supply(
                        workspace, document.getConnectionId(), DocumentEvents.DOCUMENT, document.getDocumentId(), null)
                .itemId());
        return OrganizationJobs.workspace(workspace).call(() -> mirror.saveAndFlush(document));
    }

    private void removeCollection(Connection outline, OutlineDocument document) {
        assertThat(OrganizationJobs.workspace(workspace)
                        .call(() -> collections.eraseAgain(workspace, outline.getId(), document.getCollectionId())))
                .isTrue();
    }

    private void disconnect(Connection outline) {
        ConnectionFixtures.disconnect(
                lifecycle,
                erasures,
                outline,
                Cause.byAccount(
                        "DISCONNECT", "ADMIN", developer, UUID.randomUUID().toString(), null),
                strategies.stream()
                        .filter(strategy -> IntegrationKind.OUTLINE.equals(strategy.kind()))
                        .findFirst()
                        .orElseThrow());
    }

    /**
     * The file, or nothing when the export is refused for now. A refusal fails the export. It stays open for a later
     * delivery when nobody answered.
     */
    private String exported(long account) {
        long id = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return exports.save(new AccountExport(account)).getId();
        }));
        try {
            worker.generate(id, account);
        } catch (RuntimeException unanswered) {
            assertThat(TransientFailures.isTransient(unanswered)).isTrue();
        }
        var export = Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return exports.findById(id).orElseThrow();
        }));
        if (export.getStatus() == AccountExport.Status.READY)
            return new String(Objects.requireNonNull(export.getPayload()), StandardCharsets.UTF_8);
        assertThat(export.getPayload()).isNull();
        // An open export would refuse the next one.
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            exports.deleteById(id);
        });
        return "";
    }
}
