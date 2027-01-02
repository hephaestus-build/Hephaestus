package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ModelSeeds;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RefusingTrigger;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * An instance admin acts in every organization. Row security shows one organization at a time, so an export or an
 * erasure that looks only in the organization of the account finds nothing in the others, and would report success.
 */
class ActorStoresIntegrationTest extends BaseIntegrationTest {
    /**
     * The columns of accounts that no row in another organization can name, with the reason. Each other column of this
     * kind needs an erasure that reaches each organization.
     */
    private static final Map<String, String> ONLY_IN_THE_OWN_ORGANIZATION = Map.ofEntries(
            Map.entry(
                    "case_expectation.changed_by",
                    "only the owner of a saved case writes it, and a policy binds that account"),
            Map.entry("check_mark.created_by_id", "the route needs a membership"),
            Map.entry("check_mark.removed_by_id", "the route needs a membership"),
            Map.entry("feedback_decision.actor_account_id", "the route needs a membership"),
            Map.entry(
                    "instance_llm_settings.updated_by_account_id", "the installation has one row, and no organization"),
            Map.entry(
                    "person_data_request.administrator_account_id", "a request and its admin are in one organization"),
            Map.entry("reviews.dispute.created_by_id", "only a member can open the work of an answer"),
            Map.entry("reviews.dispute.decided_by_id", "only a member can open the work of an answer"),
            Map.entry("reviews.evaluator_output.account_id", "the person who decided the dispute"),
            Map.entry("send_intent.settled_by", "a person settles only an own intent"));

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ExportRunner exports;

    @Autowired
    private AccountPurger purger;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ObjectMapper mapper;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final JdbcTemplate superuser = superuser();
    private final SchemaRowSeeder rows = new SchemaRowSeeder(superuser);
    private final TransactionTemplate writing = new TransactionTemplate(
            new DataSourceTransactionManager(Objects.requireNonNull(superuser.getDataSource())));
    private long nextId = 880_000;

    private record Place(long organization, long workspace) {}

    /** One row that names this account as the one who acted. */
    private record Row(String table, Map<String, Object> columns) {}

    private Place home;
    private Place besides;
    private Place other;
    private long operator;
    private long admin;
    private long secondAdmin;

    @BeforeEach
    void createTwoOrganizations() {
        databaseTestUtils.cleanDatabase();
        long first = id("SELECT id FROM organization WHERE first_organization");
        home = new Place(first, workspace(first, "actors"));
        besides = new Place(first, workspace(first, "besides"));
        long second = id("INSERT INTO organization(host,name) VALUES ('actors.example.test','Course') RETURNING id");
        other = new Place(second, workspace(second, "actors"));
        operator = instanceAdmin("Operator");
        admin = instanceAdmin("Sam");
        secondAdmin = instanceAdmin("Lee");
        // An erasure refuses an administrator, so the account that acted as one is none any more.
        owner.update("UPDATE account SET app_role='USER', organization_admin=false WHERE id=?", admin);
    }

    @Test
    void shouldExportAndEraseWhatAnAdminDidInEachOrganization() {
        for (var place : List.of(home, besides, other))
            for (long actor : new long[] {admin, secondAdmin}) seed(place, actor);
        var kept = rowsNaming(secondAdmin);
        var named = rowsNaming(admin);
        assertThat(named.keySet())
                .as("a column that can name an admin of another organization needs an erasure there and a row here")
                .containsExactlyInAnyOrderElementsOf(actorColumns());
        var id = personData.preview(operator, admin, List.of()).request().getId();
        var stores = personDataSteps
                .previewFile(exports, personData, transactions, id)
                .path("stores");

        for (var store : actorStores())
            assertThat(stores.path(store))
                    .as(store)
                    .hasSizeGreaterThanOrEqualTo(3)
                    .doesNotHaveDuplicates();
        assertThat(stores.path("emergency_access"))
                .extracting(grant -> grant.path("workspace_id").asLong())
                .containsExactlyInAnyOrder(home.workspace(), besides.workspace(), other.workspace());
        assertThat(stores.path("plan_program_person"))
                .as("the draft and the version of a program in each workspace")
                .extracting(name -> name.path("workspace_id").asLong())
                .containsExactlyInAnyOrder(
                        home.workspace(),
                        home.workspace(),
                        besides.workspace(),
                        besides.workspace(),
                        other.workspace(),
                        other.workspace());
        assertThat(stores.toString()).contains("Words of " + admin).doesNotContain("Words of " + secondAdmin);

        erase(id);

        assertThat(state(id)).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(rowsNaming(admin)).isEmpty();
        assertThat(rowsNaming(secondAdmin)).isEqualTo(kept);
        var receipts = receipts(id);
        for (var store : actorStores())
            assertThat(Objects.requireNonNull(receipts.get(store)).organizations())
                    .as(store)
                    .containsOnlyKeys(home.organization(), other.organization())
                    .containsEntry(other.organization(), 1L);
        assertThat(owner.queryForList(
                        "SELECT instance_admin_id IS NULL AND reason IS NULL AND ended_at IS NOT NULL FROM emergency_access"
                                + " WHERE instance_admin_id IS DISTINCT FROM ?",
                        Boolean.class,
                        secondAdmin))
                .as("an open access ends with the erasure of its admin")
                .containsExactly(true, true, true);
    }

    private enum Fate {
        ABSENT,
        WRITTEN,
        WRITTEN_AND_REMOVED,
        ROLLED_BACK,
        /** The writer began before the erasure and commits after it was accepted. */
        STILL_OPEN
    }

    /** What is left is what a model says: every row of the others as it was, and nothing of the erased person. */
    @Test
    void shouldLeaveWhatTheModelSaysAfterRandomWritesAndAnErasure() throws Exception {
        for (long seed : ModelSeeds.atLeast(3)) {
            createTwoOrganizations();
            var random = new Random(seed);
            var open = new ArrayList<Row>();
            var fates = new TreeMap<String, Fate>();
            var writes = new ArrayList<Runnable>();
            for (var store : actorStores())
                for (var place : List.of(home, besides, other))
                    for (long actor : new long[] {admin, secondAdmin}) {
                        var row = row(store, place, actor);
                        var fate = Fate.values()[random.nextInt(Fate.values().length)];
                        fates.put(store + " in " + place.workspace() + " by " + actor, fate);
                        writes.add(() -> write(row, fate, open));
                    }
            Collections.shuffle(writes, random);
            String history = "seed " + seed + ": " + fates;
            writes.forEach(Runnable::run);
            var writer = HeldTransaction.holdIn(writing, superuser, () -> open.forEach(this::insert));
            var id = personData.preview(operator, admin, List.of()).request().getId();
            personData.requestErasure(id, operator, true, false);
            if (random.nextBoolean()) personData.run(id);
            writer.commitAfter(CompletableFuture.completedFuture(null));
            var kept = rowsNaming(secondAdmin);
            assertThat(rowsNaming(admin)).as(history).isNotEmpty();

            personData.run(id);

            assertThat(state(id)).as(history).isEqualTo(PersonDataRequest.State.COMPLETE);
            assertThat(rowsNaming(admin)).as(history).isEmpty();
            assertThat(tablesWith("Words of " + admin)).as(history).isEmpty();
            assertThat(rowsNaming(secondAdmin)).as(history).isEqualTo(kept);
            var left = actorTables();
            personData.run(id);
            assertThat(actorTables()).as("%s, erased twice", history).isEqualTo(left);
        }
    }

    /** The model must see it when one step of an erasure changes nothing. */
    @Test
    void shouldFindTheRowsThatAStepOfTheErasureForgets() {
        seed(home, admin);
        owner.execute("""
                CREATE FUNCTION public.test_forget() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RETURN OLD; END $$
                """);
        owner.execute("CREATE TRIGGER test_forget BEFORE UPDATE ON public.review FOR EACH ROW"
                + " EXECUTE FUNCTION public.test_forget()");
        try {
            erase(personData.preview(operator, admin, List.of()).request().getId());

            assertThat(rowsNaming(admin)).containsKey("review.requested_by_id");
            assertThat(tablesWith("Words of " + admin)).contains("review");
        } finally {
            owner.execute("DROP TRIGGER test_forget ON public.review");
            owner.execute("DROP FUNCTION public.test_forget()");
        }
    }

    private void write(Row row, Fate fate, List<Row> open) {
        switch (fate) {
            case ABSENT -> {}
            case WRITTEN -> insert(row);
            case WRITTEN_AND_REMOVED ->
                writing.executeWithoutResult(status -> {
                    var written = contents(row.table());
                    insert(row);
                    var removed = contents(row.table());
                    removed.removeAll(written);
                    assertThat(superuser.update(
                                    "DELETE FROM " + row.table() + " t WHERE to_jsonb(t)::text = ?",
                                    removed.getFirst()))
                            .isOne();
                });
            case ROLLED_BACK ->
                writing.executeWithoutResult(status -> {
                    insert(row);
                    status.setRollbackOnly();
                });
            case STILL_OPEN -> open.add(row);
        }
    }

    /** The step and the work in the other organizations are one transaction. */
    @Test
    void shouldLeaveTheErasureOpenWhenOneOrganizationFails() {
        seed(home, admin);
        seed(other, admin);
        long refused = id(
                "SELECT id FROM connection_audit WHERE workspace_id=? AND actor_account_id=?",
                other.workspace(),
                admin);
        var id = personData.preview(operator, admin, List.of()).request().getId();
        try (var _ = new RefusingTrigger("connection_audit", "UPDATE", "id", refused)) {
            erase(id);

            assertThat(state(id)).isNotEqualTo(PersonDataRequest.State.COMPLETE);
            assertThat(receipts(id)).doesNotContainKey("connection_audit");
            assertThat(actors("connection_audit", "actor_account_id", home)).containsExactly(admin);
            assertThat(actors("connection_audit", "actor_account_id", other)).containsExactly(admin);
        }

        erase(id);

        assertThat(state(id)).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(rowsNaming(admin)).isEmpty();
    }

    /** The step of the consent events is over when the step of the jobs writes this row. */
    @Test
    void shouldEraseARowThatAnotherOrganizationStoresWhileTheErasureRuns() {
        seed(home, admin);
        seed(other, admin);
        owner.execute("""
                CREATE FUNCTION public.test_late_actor_row() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER AS $$
                BEGIN
                    INSERT INTO slack.channel_consent_event(
                        id, workspace_id, slack_channel_id, to_state, actor_account_id, created_at)
                    VALUES (879999, %d, 'CLATE', 'ACTIVE', %d, now());
                    RETURN NULL;
                END $$
                """.formatted(other.workspace(), admin));
        owner.execute("""
                CREATE TRIGGER test_late_actor_row AFTER UPDATE ON public.sync_job FOR EACH ROW
                WHEN (OLD.workspace_id = %d) EXECUTE FUNCTION public.test_late_actor_row()
                """.formatted(home.workspace()));
        try {
            var id = personData.preview(operator, admin, List.of()).request().getId();

            erase(id);

            assertThat(state(id)).isEqualTo(PersonDataRequest.State.COMPLETE);
        } finally {
            owner.execute("DROP TRIGGER test_late_actor_row ON public.sync_job");
            owner.execute("DROP FUNCTION public.test_late_actor_row()");
        }
        assertThat(owner.queryForList(
                        "SELECT actor_account_id FROM slack.channel_consent_event WHERE slack_channel_id='CLATE'",
                        Long.class))
                .containsExactly((Long) null);
        assertThat(rowsNaming(admin)).isEmpty();
    }

    @Test
    void shouldClearTheAuditRowsThatAnyOrganizationStoresAfterTheErasure() {
        var id = personData.preview(operator, admin, List.of()).request().getId();
        erase(id);
        assertThat(state(id)).isEqualTo(PersonDataRequest.State.COMPLETE);
        for (var place : List.of(home, other))
            for (long actor : new long[] {admin, secondAdmin})
                for (var store : List.of("auth_event", "config_audit_event", "config_audit_event_acting_account"))
                    insert(row(store, place, actor));

        purger.anonymizeLateAuditRows();

        assertThat(rowsNaming(admin)).isEmpty();
        for (var place : List.of(home, other)) {
            assertThat(actors("auth_event", "acting_account_id", place)).contains(secondAdmin);
            assertThat(actors("config_audit_event", "actor_account_id", place)).contains(secondAdmin);
            assertThat(actors("config_audit_event", "acting_account_id", place)).contains(secondAdmin);
        }
    }

    /** Each of these rows keeps its key when another person takes the place of the selected one. */
    @Test
    void shouldLeaveTheRowThatNamesAnotherPersonAfterTheSelection() {
        insert(row("provider_event_replay", home, admin));
        long server = id("""
                INSERT INTO integration_server(organization_id,type,server_url)
                VALUES (?,'GITHUB','https://first-admin.example.test') RETURNING id
                """, home.organization());
        owner.update(
                "INSERT INTO first_admin(organization_id,server_id,subject) VALUES (?,?,'42')",
                home.organization(),
                server);
        var person = new PersonScope(admin, List.of(new PersonIdentity(server, "42", null)), List.of());
        var selected = new HashMap<PersonDataCatalog.Store, PersonDataSelection>();
        for (var catalog : catalogs)
            for (var store : personDataSteps.of(catalog))
                if (Set.of("provider_event_replay", "first_admin").contains(store.store()))
                    selected.put((PersonDataCatalog.Store) store, store.select(person));
        assertThat(selected.values())
                .hasSize(2)
                .allSatisfy(selection -> assertThat(selection.rows()).hasSize(1));
        owner.update("UPDATE provider_event SET replayed_by=?", secondAdmin);
        owner.update("UPDATE first_admin SET subject='43'");

        selected.forEach((store, selection) -> {
            assertThat(store.export(selection, person)).as(store.store()).isEmpty();
            assertThat(store.erase(selection, person)).as(store.store()).isZero();
        });

        assertThat(owner.queryForList("SELECT replayed_by FROM provider_event", Long.class))
                .containsExactly(secondAdmin);
        assertThat(owner.queryForList("SELECT subject FROM first_admin", String.class))
                .containsExactly("43");
    }

    private void erase(UUID id) {
        personData.requestErasure(id, operator, true, false);
        personData.run(id);
    }

    private PersonDataRequest.State state(UUID id) {
        return personData.get(id).request().getState();
    }

    private Map<String, PersonDataStoreReceipt> receipts(UUID id) {
        return PersonDataStoreReceipt.read(
                mapper,
                Objects.requireNonNull(owner.queryForObject(
                        "SELECT completed_json FROM person_data_request WHERE id=?", String.class, id)));
    }

    private Set<String> actorStores() {
        return catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(ActorStore.class::isInstance)
                .map(PersonDataContributor::store)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private void seed(Place place, long actor) {
        for (var store : actorStores()) insert(row(store, place, actor));
        seedProgram(place, actor);
    }

    /** Programs have no actor store. Their functions compare the account in all organizations at once. */
    private void seedProgram(Place place, long actor) {
        var id = UUID.randomUUID();
        insert(new Row(
                "plan_program",
                Map.of("id", id, "workspace_id", place.workspace(), "audience", "WORKSPACE", "author_id", actor)));
        insert(new Row(
                "plan_program_version",
                Map.of("program_id", id, "number", 1, "workspace_id", place.workspace(), "author_id", actor)));
    }

    /** A new actor store fails here until it has a row for these tests. */
    private Row row(String store, Place place, long actor) {
        var now = Timestamp.from(Instant.now());
        var later = Timestamp.from(Instant.now().plusSeconds(3600));
        long id = nextId++;
        String words = "Words of " + actor;
        Map<String, Object> organization =
                Map.of("organization_id", place.organization(), "workspace_id", place.workspace());
        Map<String, Object> config = with(
                organization,
                Map.of(
                        "id", id,
                        "actor_kind", "USER",
                        "entity_type", "WORKSPACE_STATUS",
                        "entity_id", "1",
                        "action", "UPDATED",
                        "changed_keys", new String[] {"status"}));
        Map<String, Object> workspace = Map.of("workspace_id", place.workspace());
        Map<String, Object> failed = with(
                workspace,
                Map.of(
                        "id",
                        id,
                        "provider",
                        "github",
                        "payload",
                        "{}".getBytes(StandardCharsets.UTF_8),
                        "state",
                        "DEAD",
                        "error_class",
                        "Failure",
                        "ended_at",
                        now));
        return switch (store) {
            case "auth_event" ->
                new Row(
                        "auth_event",
                        with(
                                organization,
                                Map.of(
                                        "id", id,
                                        "account_id", actor,
                                        "acting_account_id", actor,
                                        "event_type", "WORKSPACE_DELETION",
                                        "result", "SUCCESS")));
            case "config_audit_event" -> new Row("config_audit_event", with(config, Map.of("actor_account_id", actor)));
            case "config_audit_event_acting_account" ->
                new Row("config_audit_event", with(config, Map.of("acting_account_id", actor)));
            case "connection_audit" ->
                new Row(
                        "connection_audit",
                        with(workspace, Map.of("id", id, "connection_id", id, "actor_account_id", actor)));
            case "connection_pause" ->
                new Row(
                        "connection",
                        with(
                                with(workspace, Map.of("id", id, "kind", "GITLAB", "state", "ACTIVE")),
                                Map.of(
                                        "config",
                                        "{\"mode\":\"GITLAB\"}",
                                        "origin",
                                        "https://gitlab.example.org",
                                        "server_url",
                                        "https://gitlab.example.org",
                                        "gitlab_group_id",
                                        id,
                                        "paused_at",
                                        now,
                                        "paused_by",
                                        actor)));
            case "emergency_access" ->
                new Row(
                        "emergency_access",
                        with(
                                workspace,
                                Map.of(
                                        "id", id,
                                        "instance_admin_id", actor,
                                        "reason", words,
                                        "started_at", now,
                                        "expires_at",
                                                Timestamp.from(now.toInstant().plusSeconds(3600)))));
            case "item_event_requester" ->
                new Row(
                        "item_event",
                        with(
                                workspace,
                                Map.of(
                                        "item_id", id,
                                        "name", "opened",
                                        "found_by", "REQUEST",
                                        "item_version", "v1",
                                        "requested_by_id", actor)));
            case "learning_entry_version" ->
                new Row(
                        "learning_entry_version",
                        with(
                                workspace,
                                Map.of(
                                        "id",
                                        id,
                                        "learning_entry_id",
                                        id,
                                        "type",
                                        "COMPETENCY",
                                        "number",
                                        1,
                                        "name",
                                        "Small changes",
                                        "summary",
                                        "Why",
                                        "created_by_id",
                                        actor,
                                        "updated_by_id",
                                        actor)));
            case "oauth_state_nonce" ->
                new Row("oauth_state_nonce", with(workspace, Map.of("kind", "GITHUB", "actor_account_id", actor)));
            case "provider_event_replay" -> new Row("provider_event", with(failed, Map.of("replayed_by", actor)));
            case "provider_event_closure" ->
                new Row(
                        "provider_event",
                        with(failed, Map.of("closed_at", now, "close_reason", "HANDLED", "closed_by", actor)));
            case "review" ->
                new Row(
                        "review",
                        with(
                                workspace,
                                Map.of(
                                        "item_id", id,
                                        "item_kind", "github.issue",
                                        "origin", "REQUEST",
                                        "audience", "OPERATIONAL",
                                        "version_kind", "ITEM_REVISION",
                                        "status", "COMPLETE",
                                        "completed_at", now,
                                        "question", words,
                                        "requested_by_id", actor)));
            case "review_batch" ->
                new Row(
                        "review_batch",
                        with(
                                workspace,
                                Map.of(
                                        "kind", "github.issue",
                                        "from_at", now,
                                        "to_at", later,
                                        "requested_by_account_id", actor,
                                        "confirmed_by_account_id", actor)));
            case "review_schedule" ->
                new Row(
                        "review_schedule",
                        with(
                                workspace,
                                Map.of(
                                        // A workspace has one schedule for each kind.
                                        "kind",
                                        actor == admin ? "github.issue" : "github.pull_request",
                                        "lookback_days",
                                        1,
                                        "created_by_account_id",
                                        actor)));
            case "slack_channel_consent_event" ->
                new Row(
                        "slack.channel_consent_event",
                        with(
                                workspace,
                                Map.of(
                                        "id", id,
                                        "slack_channel_id", "C1",
                                        "to_state", "ACTIVE",
                                        "actor_account_id", actor,
                                        "reason", words)));
            case "sync_job" ->
                new Row(
                        "sync_job",
                        with(
                                workspace,
                                Map.of(
                                        "id", id,
                                        "connection_id", id,
                                        "kind", "GITHUB",
                                        "type", "RECONCILIATION",
                                        "trigger_source", "MANUAL",
                                        "status", "SUCCEEDED",
                                        "triggered_by_account_id", actor)));
            case "workflow_decision" ->
                new Row(
                        "workflow_decision",
                        with(workspace, Map.of("workflow_key", "actors", "revision", id, "admin_id", actor)));
            default -> throw new AssertionError("Add a row for the actor store " + store);
        };
    }

    private static Map<String, Object> with(Map<String, Object> some, Map<String, Object> more) {
        var all = new HashMap<>(some);
        all.putAll(more);
        return all;
    }

    /** The schema owner can write in each organization, but it cannot switch the foreign keys off. */
    private static JdbcTemplate superuser() {
        var database = PostgreSQLTestContainer.administrator();
        return new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    /** The parents of the rows do not matter here, so no foreign key is checked. */
    private void insert(Row row) {
        writing.executeWithoutResult(status -> {
            superuser.execute("SET LOCAL session_replication_role = replica");
            superuser.queryForObject(
                    "SELECT set_config('hephaestus.organization_id', organization_id::text, true) FROM workspace WHERE id=?",
                    String.class,
                    row.columns().get("workspace_id"));
            rows.insert(row.table(), row.columns());
        });
    }

    /**
     * Each column that can keep the account of somebody who acted, from the foreign keys. A key that also contains the
     * organization cannot name an account of another one.
     */
    private Set<String> accountColumns() {
        var columns = new TreeSet<>(owner.queryForList("""
                SELECT f.conrelid::regclass::text || '.' || a.attname FROM pg_constraint f
                  JOIN pg_attribute a ON a.attrelid=f.conrelid AND a.attnum=f.conkey[1]
                 WHERE f.contype='f' AND f.confrelid='public.account'::regclass AND cardinality(f.conkey)=1
                   AND f.conparentid=0 AND (f.confdeltype='n' OR (f.confdeltype='a' AND a.attname<>'account_id'))
                """, String.class));
        // These columns have no foreign key.
        columns.addAll(List.of("provider_event.replayed_by", "provider_event.closed_by"));
        return columns;
    }

    private Set<String> actorColumns() {
        var columns = new HashSet<>(accountColumns());
        columns.removeAll(ONLY_IN_THE_OWN_ORGANIZATION.keySet());
        return columns;
    }

    private Map<String, List<JsonNode>> rowsNaming(long account) {
        var found = new TreeMap<String, List<JsonNode>>();
        for (var column : accountColumns()) {
            int point = column.lastIndexOf('.');
            String table = column.substring(0, point);
            var here = owner
                    .queryForList(
                            "SELECT to_jsonb(t)::text FROM " + table + " t WHERE t." + column.substring(point + 1)
                                    + "=? ORDER BY 1",
                            String.class,
                            account)
                    .stream()
                    .map(mapper::readTree)
                    .toList();
            if (!here.isEmpty()) found.put(column, here);
        }
        return found;
    }

    private List<String> contents(String table) {
        return new ArrayList<>(
                superuser.queryForList("SELECT to_jsonb(t)::text FROM " + table + " t ORDER BY 1", String.class));
    }

    private Map<String, List<String>> actorTables() {
        var tables = new TreeMap<String, List<String>>();
        for (var column : accountColumns())
            tables.computeIfAbsent(column.substring(0, column.lastIndexOf('.')), this::contents);
        return tables;
    }

    /** Looks in every column of every table, so that no list of personal columns can hide one. */
    private List<String> tablesWith(String words) {
        return superuser.queryForList("""
                        SELECT oid::regclass::text FROM pg_class WHERE relkind IN ('r','p') AND NOT relispartition
                          AND relnamespace::regnamespace::text NOT IN ('pg_catalog','information_schema')
                        """, String.class).stream()
                .map(Objects::requireNonNull)
                .filter(table -> Boolean.TRUE.equals(superuser.queryForObject(
                        "SELECT EXISTS (SELECT FROM " + table + " t WHERE strpos(t::text, ?) > 0)",
                        Boolean.class,
                        words)))
                .toList();
    }

    private List<@Nullable Long> actors(String table, String column, Place place) {
        return owner.queryForList(
                "SELECT " + column + " FROM " + table + " WHERE workspace_id=? AND " + column + " IS NOT NULL",
                Long.class,
                place.workspace());
    }

    private long workspace(long organization, String slug) {
        return id("""
                INSERT INTO workspace(organization_id,display_name,slug,status,created_at)
                VALUES (?,'Team',?,'ACTIVE',now()) RETURNING id
                """, organization, slug);
    }

    private long instanceAdmin(String name) {
        return id("""
                INSERT INTO account(organization_id,display_name,app_role,organization_admin)
                VALUES (?,?,'APP_ADMIN',true) RETURNING id
                """, home.organization(), name);
    }

    private long id(String statement, Object... values) {
        return Objects.requireNonNull(owner.queryForObject(statement, Long.class, values));
    }
}
