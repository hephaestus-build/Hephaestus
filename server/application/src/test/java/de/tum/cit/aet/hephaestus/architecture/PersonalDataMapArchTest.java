package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.SecurityRetentionDeletionProof;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Makes {@code docs/admin/dsms/personal-data-map.mdx} enforceable: a new table has to be classified
 * before it can ship. {@link PersonalDataInventoryArchTest} checks the declarations and citations.
 *
 * <p>The authority is the migrated PostgreSQL schema, so a native table without a JPA mapping is
 * classified too. A table declared free of personal data must not reference a person: the schema,
 * not the declaration, decides which columns do. The schema needs a database, so this rule runs in
 * the integration tier.
 */
class PersonalDataMapArchTest extends BaseIntegrationTest {

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    @Autowired
    private ApplicationContext beans;

    /**
     * Tables that hold no personal data and therefore need no row in the map: instance and workspace
     * configuration, the practice and LLM catalogues, provider connections and their credentials,
     * repository metadata vocabularies, and runtime bookkeeping. A table that stores an account
     * reference or a contributor identity belongs in the map instead, including when the row records
     * an operator's own action rather than a contributor's work. An association table qualifies only
     * when neither side of the link is a person: {@code github.issue_assignee} and
     * {@code gitlab.reviewer} carry a {@code user_id} and are mapped.
     *
     * <p>{@code operator_statement} is an exception. It is here and in the map, because its texts can name a person but
     * nothing links them to one.
     */
    private static final Set<String> NOT_PERSONAL_DATA = Set.of(
            // The connection that can read an item.
            "item_connection",
            // The connection that a workspace chose for a repository, and the time of a pause.
            "repository_connection",
            // A relation names two items on the same connection.
            "item_relation",
            // A tool, problem and repair, with the time and source revision. The workspace owns the notice.
            "notice",
            // Erasure bookkeeping, like person_data_reply_deletion: a workspace and the ids of its connections whose
            // login the workspace's purge erases, no account. The purge deletes it when it erases the login, and a
            // workspace's deletion removes it. Erasing it as a person's row would undo that erasure.
            "workspace_namespace_erasure_connection",
            // The server origin, confirmation time and hold name no person. The audit event records the admin.
            "connection_public_address",
            // The switch of the public usage page, no account.
            "public_usage_policy",
            // What an admin wrote for everybody: who runs the server and where people find help. These texts can name a
            // person, but no column refers to an account or a contributor, so no erasure can select them. An instance
            // admin changes them. The map describes them.
            "operator_statement",
            // The two times of the last restore, no account.
            "database_restore",
            // The instance's one restore barrier row: its times and the count of each outcome, no account.
            "restore_barrier",
            // The instance's one restore hold: whether it is on, since when and its revision, no account. The audit
            // event
            // records the admin.
            // A workspace's read of a provider work item for one barrier: the target key and times.
            "restore_target_read",
            // A board that was sent for a review: a workspace, a kind, a random key and a time, no account. The sender
            // is
            // on each version.
            "captured_work",
            // The feedback written from a board's reviews and the rows that it rests on: no account.
            "board_feedback",
            "board_feedback_source",
            // The number of an item's news, and a problem in its feedback plan. The problem row has no account. Its
            // places and names are cut out of the statement of a result, and a name can be a login. ErasedPlanWords
            // clears them with each result about the problem. The people whom the plan tells it are in the
            // feedback_plan store, whose step also deletes a problem that only the erased person was to be told.
            "item_news_head",
            "feedback_plan_problem",
            // A pending provider repair keeps this authorization reference. It names no person or provider resource.
            "provider_resource_operation_owner",
            // The provider hooks of a connection: provider ids, a URL fingerprint and an Outline route key. No person.
            "connection_webhook",
            "connection_webhook_registration",
            // The queue points at a commit and holds no email and no user.
            "git.account_question",
            "git.commit_actor",
            // The provider and its ID of a repository. It names no person.
            "git.repository",
            // A connection id, credential generation and deadline. No credential value or person.
            "provider_credential_pause",
            // Slack locators of the replies that an erasure deletes, and each delete's outcome: team, DM channel and
            // message ids and a question entry id, no words. It goes with the request's completion.
            "person_data_reply_deletion",
            "connection_activity",
            "fx_rate",
            // One time: how far the next redelivery run reads back in the GitHub App's delivery list.
            "github.webhook_redelivery_position",
            "integration_server",
            "integration_app",
            "organization",
            "privacy_journal_backup_horizon", // Only dates from the instance backup job.
            "privacy_journal_prune_floor", // Only the instance journal retention boundary.
            "jwt_signing_key",
            // Sealed instance secrets, such as the key of the namespace reservations: key material with no person.
            "system_secret",
            // Instance keys that sign provenance records: key material with no person, kept for the life of the
            // instance.
            "provenance_signing_key",
            "llm_budget",
            "llm_call_permit",
            "llm_call_pool",
            "llm_connection",
            "llm_model",
            "llm_model_price",
            "llm_model_workspace_grant",
            // The instance model of each personal tier: configuration, no person.
            "personal_model_assignment",
            "login_provider",
            "item", // Technical source references; personal proof is stored in the mapped result tables.
            "practice",
            "review_batch_target",
            // Frozen practice/model configuration and typed readiness flags contain no person or captured words.
            "review_practice",
            // RunSelection stores workflow version references or a refusal code, plus the dispatch state.
            "review_assignment",
            "learning_catalog_entry",
            "practice_group",
            // What an outcome, an activity or a resource is, its drawings and its links. Who wrote a text is in its
            // version.
            "learning_entry",
            "learning_entry_picture",
            "learning_link",
            // When the workspace got its copy of the catalog, with no person.
            "learning_settings",
            // When the workspace got its copy of the catalog, with no person.
            "practice_settings",
            // When a version of a practice came into use, with no person: the audit entry names who changed it.
            "practice_version_use",
            // Programs and prompts that check practices. It records no author; practice_version records its own.
            "workflow_version",
            // Version pointers, the revision and conversion refusal codes keyed by version.
            "workflow_head",
            // The switches of Mentoring and Reviews, and how often each was turned off, with no person.
            "mentoring_organization",
            "mentoring_settings",
            "mentoring_connection",
            "review_organization",
            // Scope modes and version only. The selections stay on memberships and repository targets.
            "review_settings",
            "review_scope_repository",
            // A ReplicaSet's template hash, a release version, a commit and an image digest.
            "provider_event_step", // Event ids and step names contain no person data.
            // The linked memberships and grants have separate stores. The containers have no person reference.
            "outline.collection",
            "outline.group",
            "outline.collection_group_membership",
            "figma.selection",
            // The trace key identifies an operation. The end time controls the release of its pinned artifacts.
            "artifact_trace",
            "organization_erasure",
            // Repositories, teams, labels and the links between items of GitHub, and what a workspace follows of them.
            "github.connected_repository",
            "github.deleted_item",
            "github.discussion_label",
            "github.issue_label",
            "github.issue_type",
            "github.label",
            "github.organization",
            "git.commit_parent",
            "github.commit",
            "github.project_field",
            "github.project_field_option",
            "github.project_item",
            "github.pull_request_commit",
            "github.pull_request_label",
            "github.repository",
            "github.team",
            "github.team_repository",
            "github.workspace_organization",
            "github.workspace_team",
            // Groups, projects, labels and the links between items of GitLab, and what a workspace follows of them.
            "gitlab.connected_project",
            "gitlab.deleted_item",
            "gitlab.group",
            "gitlab.issue_label",
            "gitlab.item_retry",
            "gitlab.label",
            "gitlab.merge_request_commit",
            "gitlab.merge_request_label",
            "gitlab.project",
            "gitlab.stopped_project",
            "gitlab.workspace_group",
            "gitlab.workspace_group_settings",
            "workspace_sync_state", // The selection of repositories and the times of syncs. It names no person.
            "workspace_model_assignment",
            "workspace_llm_connection",
            // The shared link has no recipient, creator or record of who used it.
            "workspace_join_link",
            "workspace_llm_model",
            "workspace_slug_history",
            // Namespace labels with no account or contributor reference; erasure replaces a person's with a token.
            "workspace_slug_reservation",
            // The questions, what a Review looked at and the links between an answer, a Finding and Learning. They are
            // text of the workspace or keys.
            "reviews.criterion",
            "reviews.criterion_version",
            "reviews.answer_option",
            "reviews.criterion_learning",
            "reviews.workflow_version_criterion",
            "reviews.review_coverage",
            "reviews.review_not_checked",
            "reviews.finding",
            "reviews.finding_learning",
            "reviews.check_finding",
            // No column refers to a person. AnswerText replaces the words of an erased person in these answers.
            "reviews.review_check",
            "reviews.finding_version",
            // Admission and publication refuse a passage of a document, so both hold only the version of a practice.
            "reviews.criterion_basis",
            "reviews.finding_basis");

    /** Closed list of personal data retained for security: every addition requires an accepted ADR. */
    private static final Map<String, SecurityRetention> SECURITY_RETENTION = Map.of(
            "provider_resource_operation",
            new SecurityRetention(
                    "docs/decisions/0101-a-connection-cannot-adopt-an-upstream-resource-whose-removal-is-unresolved.md",
                    "Protect the integrity of adopted resources against unresolved removals at a provider",
                    "Legitimate interest in integrity and security, GDPR Art. 6(1)(f)",
                    "Delete when the fence resolves or an instance admin releases it",
                    "de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationDeletionIntegrationTest"));

    private record SecurityRetention(
            String adr, String purpose, String legalBasis, String deletionTrigger, String deletionProof) {}

    @Test
    void securityRetentionIsExplicitPersonalDataWithAnAcceptedDecisionAndDeletionProof() throws Exception {
        String map = Files.readString(PersonalDataInventoryArchTest.MAP);
        assertThat(SECURITY_RETENTION.keySet())
                .as(
                        "SECURITY_RETENTION is closed: adding a table requires an accepted ADR and deletion integration proofs")
                .isSubsetOf(tableNames());
        assertThat(map).contains("## Security retention");
        for (var entry : SECURITY_RETENTION.entrySet()) {
            SecurityRetention retention = entry.getValue();
            assertThat(retention.adr()).startsWith("docs/decisions/").endsWith(".md");
            assertThat(Files.readString(PersonalDataInventoryArchTest.REPOSITORY_ROOT.resolve(retention.adr())))
                    .contains("**Status:** Accepted");
            assertThat(retention.purpose()).isNotBlank();
            assertThat(retention.legalBasis()).contains("integrity", "security", "6(1)(f)");
            assertThat(retention.deletionTrigger()).contains("resolves", "admin releases");
            assertThat(map)
                    .contains(
                            "`" + entry.getKey() + "`",
                            retention.purpose(),
                            retention.legalBasis(),
                            retention.deletionTrigger());
            Class<?> proof = Class.forName(retention.deletionProof());
            assertThat(BaseIntegrationTest.class.isAssignableFrom(proof)).isTrue();
            SecurityRetentionDeletionProof declaration =
                    proof.getDeclaredAnnotation(SecurityRetentionDeletionProof.class);
            assertThat(declaration).isNotNull();
            assertThat(declaration.table()).isEqualTo(entry.getKey());
            assertThat(declaration.resolution()).isNotEqualTo(declaration.adminRelease());
            assertThat(proof.getDeclaredMethod(declaration.resolution()).isAnnotationPresent(Test.class))
                    .isTrue();
            assertThat(proof.getDeclaredMethod(declaration.adminRelease()).isAnnotationPresent(Test.class))
                    .isTrue();
        }
    }

    @Test
    void securityRetentionHasNoWorkspaceOrPersonPointer() {
        for (String table : SECURITY_RETENTION.keySet()) {
            assertThat(fixtureRows.queryForObject("""
                    SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid
                    JOIN pg_namespace n ON n.oid = t.relnamespace
                    WHERE n.nspname = 'public' AND t.relname = ? AND c.contype = 'f'
                    """, Long.class, table))
                    .as("SECURITY_RETENTION holds provider identifiers, never foreign keys to owners: %s", table)
                    .isZero();
            assertThat(fixtureRows.queryForList("""
                    SELECT column_name FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = ? AND column_name IN
                    ('workspace_id', 'user_id', 'person_id', 'account_id', 'identity_id', 'subject_id', 'connection_id')
                    """, String.class, table))
                    .as("SECURITY_RETENTION has no workspace or person pointer: %s", table)
                    .isEmpty();
        }
    }

    /**
     * The namespace of a source, like a repository's {@code owner/name}: the name of the provider account that a
     * connection is installed on, and the repository that a workspace monitors. It is a person's login when the account
     * is a personal one. Person export lists it, and it stays while the source exists.
     */
    private static final Set<String> SOURCE_NAMESPACE =
            Set.of("github.connected_repository.name_with_owner", "github.repository.name_with_owner");

    /** Columns whose name matches the person heuristic but that hold no person. */
    private static final Map<String, String> NOT_A_PERSON = Map.ofEntries(
            Map.entry("artifact_trace.owner_id", "The operation that pinned the artifacts"),
            Map.entry(
                    "reviews.evidence.is_subject",
                    "whether the quote is the part of the work that the answer is about"),
            Map.entry(
                    "git.account_question.actor_id",
                    "A key of a Git actor. Erasure deletes the question with the address"),
            Map.entry("git.commit_actor.actor_id", "The role keeps the key of the emptied actor after erasure"),
            Map.entry("git.actor_account.actor_id", "A key of a Git actor. Erasure removes the link by its user_id"),
            Map.entry("item_event.found_by", "How the event was found: a fixed code"),
            Map.entry("item_relation.from_member", "The id of a comment, a commit or another member of an item"),
            Map.entry("item_relation.to_member", "The id of a comment, a commit or another member of an item"),
            Map.entry("agreed_moment.reached_by", "The key of the event that ended the wait, or the word timeout"),
            Map.entry("artifact_reference.owner_id", "The review, the case or the trace that keeps the artifact"),
            Map.entry(
                    "case_expectation.proven_by",
                    "What proves the expected answer: the work, a person or an invented case, as a fixed word"),
            Map.entry("github.organization.login", "The login of a provider organization"),
            Map.entry("github.project.owner_id", "The GitHub id of the organization that owns the project"),
            Map.entry("llm_model.operated_by", "Who operates the model: the own organisation or the provider"),
            Map.entry(
                    "workspace_llm_model.operated_by", "Who operates the model: the own organisation or the provider"),
            Map.entry("sync_job.held_by", "The random value of the claim of the server that runs the job"));

    @Test
    void everyTableIsEitherMappedOrDeclaredFreeOfPersonalData() throws IOException {
        Set<String> mapped = PersonalDataInventoryArchTest.codeSpans();
        List<String> unclassified = new ArrayList<>();
        for (String table : tableNames()) {
            if (!mapped.contains(table) && !NOT_PERSONAL_DATA.contains(table)) {
                unclassified.add(table);
            }
        }

        assertThat(unclassified)
                .as(
                        "Classify each table in docs/admin/dsms/personal-data-map.mdx (docs/contributor/database-migration.mdx)")
                .isEmpty();
    }

    @Test
    void noAllowlistedTableHasBeenRenamedAway() {
        assertThat(NOT_PERSONAL_DATA)
                .as("NOT_PERSONAL_DATA entries that are no longer a table")
                .isSubsetOf(tableNames());
    }

    @Test
    void everyPersonalTableHasARegisteredStore() throws IOException {
        var inventory = PersonalDataInventoryArchTest.inventory(catalogs);
        PersonalDataInventoryArchTest.verifyCitations(Files.readString(PersonalDataInventoryArchTest.MAP), inventory);
        Set<String> declared = cataloguedTables(inventory);
        assertThat(inventory.dependents().keySet()).isSubsetOf(tableNames());
        Set<String> required = tableNames();
        required.removeAll(NOT_PERSONAL_DATA);
        required.removeAll(SECURITY_RETENTION.keySet());
        // What a person keeps for themself uses account export and purge. A staff preview must not identify it.
        required.removeAll(Set.of("plan_goal", "feedback_preference", "own_note", "plan_step"));
        // The export reads each session in the runtime. The erasure removes the rows with an erasure of each store.
        required.remove("session");
        // The copy store exports and deletes both rows together. A second store would freeze a second selection.
        assertThat(required).contains("comment_placement", "feedback_copy");
        assertThat(TestDataOwner.contributors(catalogs)).anySatisfy(store -> {
            assertThat(store.store()).isEqualTo("feedback_copy");
            assertThat(jdbcStore(store, 3).map(jdbc -> jdbc.getClass().getSimpleName()))
                    .contains("ExternalFeedbackPersonDataStore");
        });
        required.remove("comment_placement");
        assertThat(declared).doesNotContain("plan_goal", "feedback_preference", "own_note", "plan_step", "session");
        assertThat(beans.getBeansWithAnnotation(ErasesColumns.class).values().stream()
                        .flatMap(bean -> declared(bean).stream()))
                .contains(
                        "plan_goal.account_id",
                        "feedback_preference.account_id",
                        "own_note.account_id",
                        "plan_step.account_id",
                        "session.account_id",
                        "connection_audit.actor_account_id",
                        "connection_audit.actor_ref",
                        "connection_audit.detail");
        assertThat(declared)
                .as("Register a contributor for each personal table (docs/contributor/database-migration.mdx)")
                .containsAll(required);
        // By store id or by the table that a store erases: a store can carry another id than its table.
        assertThat(withoutRuntimeStore(required, TestDataOwner.contributors(catalogs), inventory.dependents()))
                .as("Register an erasure store for each declared table (docs/contributor/database-migration.mdx)")
                .isEmpty();
    }

    /** Texts that no store can search for the words of a person, because nothing says who wrote them. */
    private static final Map<String, String> WORDS_WITHOUT_A_WRITER = Map.ofEntries(
            Map.entry("github.issue_type", "The description of an issue type of an organization"),
            Map.entry("github.label", "The description of a label of a repository"),
            Map.entry("github.repository", "The description of a repository"),
            Map.entry("github.team", "The description of a team"),
            Map.entry("gitlab.group", "The description of a group"),
            Map.entry("gitlab.label", "The description of a label of a project"),
            Map.entry("gitlab.project", "The description of a project"),
            Map.entry("outline.collection", "The description of a collection"),
            Map.entry("sync_job", "The error that a tool gave for a synchronization"));

    /** A store keeps its id across table renames so already frozen erasures can still call it. */
    @Test
    void everyStoreOfWordsParticipatesInTheSearchBeforeErasure() throws IOException {
        var declared = cataloguedTables(PersonalDataInventoryArchTest.inventory(catalogs));
        var columns = new TreeSet<String>();
        for (var catalog : catalogs) {
            if (!(catalog instanceof IntegrationTables integration)) continue;
            for (var table : integration.tables()) {
                declared.add(table.table());
                columns.addAll(table.erasedColumns());
            }
        }
        var words = new TreeSet<String>();
        words.add("artifact");
        var text = fixtureRows.queryForList("""
                SELECT""" + OwnSchemas.name("t") + """
                || '.' || a.attname
                FROM pg_class t JOIN pg_attribute a ON a.attrelid=t.oid
                WHERE t.relnamespace IN""" + OwnSchemas.OIDS + """
                  AND t.relkind IN ('r','p') AND NOT t.relispartition AND NOT a.attisdropped AND a.attnum>0
                  AND a.atttypid IN ('text'::regtype,'varchar'::regtype,'jsonb'::regtype,'text[]'::regtype)
                """, String.class);
        for (var value : text) {
            var column = Objects.requireNonNull(value);
            var dot = column.lastIndexOf('.');
            var table = column.substring(0, dot);
            String name = column.substring(dot + 1);
            if (!declared.contains(table) || name.endsWith("_subject")) continue;
            if (columns.contains(column)
                    || name.matches(
                            "(?:.*_)?(?:text|body|message|quote|description|comment|answer|transcript|rationale|summary|markdown|prose|excerpt)"))
                words.add(table);
        }
        var stores = beans.getBeansOfType(TextErasure.Store.class).values();
        var covered = stores.stream().flatMap(store -> store.tables().stream()).toList();
        assertThat(covered)
                .as("The same text must not be rewritten by two stores")
                .doesNotHaveDuplicates();
        assertThat(words)
                .as("WORDS_WITHOUT_A_WRITER entries that hold no text, or that a store covers now")
                .containsAll(WORDS_WITHOUT_A_WRITER.keySet());
        assertThat(covered).doesNotContainAnyElementsOf(WORDS_WITHOUT_A_WRITER.keySet());
        words.removeAll(covered);
        words.removeAll(WORDS_WITHOUT_A_WRITER.keySet());
        assertThat(words)
                .as("Supply TextErasure.Store for the original words and copies in these tables")
                .isEmpty();
    }

    private Set<String> cataloguedTables(PersonalDataInventoryArchTest.Inventory inventory) {
        var declared = inventory.owners().keySet();
        var tables = new TreeSet<>(declared);
        for (var store : TestDataOwner.contributors(catalogs)) {
            if (declared.contains(store.store())) tables.addAll(tablesOf(store));
        }
        tables.addAll(inventory.dependents().keySet());
        return tables;
    }

    private static Set<String> tablesOf(PersonDataContributor store) {
        var tables = new TreeSet<String>();
        jdbcStore(store, 3).ifPresent(jdbc -> tables.add(storeField(jdbc, "table")));
        // A store without a JdbcPersonDataStore names no table itself.
        String moved = TableUses.MOVED_STORE_TABLES.get(store.store());
        if (moved != null) tables.add(moved);
        return tables;
    }

    @Test
    void aTableThatOnlyADeclarationNamesHasNoRuntimeStore() {
        var stores = List.<PersonDataContributor>of(store("t.account_id = :account", ""));
        assertThat(withoutRuntimeStore(Set.of("conversation", "export_blob"), stores, Map.of()))
                .containsExactly("export_blob");
        var dependents = Map.of("export_blob", "account_export");
        assertThat(withoutRuntimeStore(Set.of("export_blob"), stores, dependents))
                .containsExactly("export_blob");
        assertThat(withoutRuntimeStore(Set.of("export_blob"), stores, Map.of("export_blob", "conversation")))
                .isEmpty();
    }

    /** The required tables that no store in the registry erases: a declaration alone erases nothing. */
    private static List<String> withoutRuntimeStore(
            Set<String> required, List<? extends PersonDataContributor> stores, Map<String, String> dependents) {
        var covered = new TreeSet<String>();
        for (var store : stores) {
            covered.add(store.store());
            covered.addAll(tablesOf(store));
        }
        dependents.forEach((table, parent) -> {
            if (stores.stream().anyMatch(store -> store.store().equals(parent))) covered.add(table);
        });
        return required.stream()
                .filter(table -> !covered.contains(table))
                .sorted()
                .toList();
    }

    /**
     * A person column of a catalogued table needs an erasure action of a registered store that reaches it. A JDBC store
     * reaches the columns that its redaction assigns, and, when it deletes, the columns that its predicate compares
     * with the person's scope. A catalog or a store whose erasure matches otherwise declares its columns with
     * {@link ErasesColumns}. Otherwise
     * {@link #PERSON_COLUMNS_OUTSIDE_THE_CATALOG} states what erases or keeps the column. A store selected by its owner's
     * {@code account_id} would otherwise leave a second person's reference, such as a reviewer's, in place.
     */
    @Test
    void everyPersonColumnOfACataloguedTableHasAnErasureAction() throws IOException {
        var reached = erasedColumns(TestDataOwner.contributors(catalogs), catalogs);
        var unerased = unerasedColumns(
                personColumns(), cataloguedTables(PersonalDataInventoryArchTest.inventory(catalogs)), reached);
        assertThat(unerased)
                .as("person columns that no registered erasure reaches: erase them in a store, or state why")
                .isEmpty();
        assertThat(PERSON_COLUMNS_OUTSIDE_THE_CATALOG.keySet())
                .as("PERSON_COLUMNS_OUTSIDE_THE_CATALOG entries that are no longer a person column")
                .isSubsetOf(personColumns());
    }

    @Test
    void aColumnThatOnlyAPredicateOrAnUnregisteredStoreNamesHasNoErasureAction() {
        var columns = Set.of("conversation.account_id", "conversation.reviewer_account_id");
        PersonDataContributor owners = store("t.account_id = :account AND t.reviewer_account_id IS NOT NULL", "");
        PersonDataContributor redacting = store("t.account_id = :account", "account_id=NULL, last_activity_at = now()");
        assertThat(unerasedColumns(
                        columns, Set.of("conversation"), erasedColumns(List.of(owners, redacting), List.of())))
                .as("an incidental predicate or a column that the redaction leaves alone erases nothing")
                .containsExactly("conversation.reviewer_account_id");

        PersonDataContributor byOwner = store("t.account_id = :account", "");
        PersonDataContributor reviewers = store("t.reviewer_account_id = :account", "");
        assertThat(unerasedColumns(
                        columns, Set.of("conversation"), erasedColumns(List.of(byOwner, reviewers), List.of())))
                .isEmpty();
        PersonDataContributor anyReviewer =
                store("t.account_id = :account AND t.reviewer_account_id IN (SELECT id FROM account)", "");
        assertThat(unerasedColumns(
                        columns, Set.of("conversation"), erasedColumns(List.of(byOwner, anyReviewer), List.of())))
                .as("a subquery that selects no part of the person's scope erases nothing")
                .containsExactly("conversation.reviewer_account_id");
        for (String hidden : List.of(
                "t.account_id = :account AND t.reviewer_account_id IN (SELECT id FROM account /* :account */)",
                "t.account_id = :account AND t.reviewer_account_id IN"
                        + " (SELECT id FROM account ORDER BY CASE WHEN id = :account THEN 0 ELSE 1 END)",
                "t.account_id = :account AND EXISTS (SELECT 1 FROM conversation c WHERE c.reviewer_account_id = :account)",
                "t.account_id = :account AND t.note = 'reviewer_account_id = :account'",
                "t.account_id = :account AND t.reviewer_account_id = :account",
                "(t.account_id = :account) AND (t.reviewer_account_id = :account)",
                "t.account_id = :account AND CASE WHEN t.reviewer_account_id = :account THEN true"
                        + " ELSE t.reviewer_account_id IS NOT NULL END",
                "t.account_id = :account OR CASE WHEN t.reviewer_account_id = :account THEN true ELSE false END",
                "CASE WHEN t.closed_at IS NOT NULL THEN t.account_id = :account OR t.reviewer_account_id = :account"
                        + " OR t.account_id = :users ELSE false END",
                "CASE WHEN t.\"end\" IS NOT NULL THEN t.account_id = :account OR t.reviewer_account_id = :account"
                        + " OR t.account_id = :users ELSE false END")) {
            assertThat(unerasedColumns(
                            columns,
                            Set.of("conversation"),
                            erasedColumns(List.of(byOwner, store(hidden, "")), List.of())))
                    .as("only a disjunct that is one comparison selects every row of its column: %s", hidden)
                    .containsExactly("conversation.reviewer_account_id");
        }
        PersonDataContributor anyOfThem =
                store("(t.reviewer_account_id = ANY(:users)) OR t.account_id IN (:account)", "");
        assertThat(scopedColumns("t.author_id = :account")).containsExactly("author_id");
        assertThat(scopedColumns("t.\"case\" = 2 OR t.reviewer_account_id = :account"))
                .as("a quoted identifier is a name, not a keyword")
                .containsExactly("reviewer_account_id");
        assertThat(
                        scopedColumns(
                                "t.vendor_id = :account OR (CASE WHEN t.ended THEN true END) OR t.reviewer_account_id = :account"))
                .as("an OR after a closed CASE is a top-level OR again")
                .containsExactly("reviewer_account_id", "vendor_id");
        assertThat(unerasedColumns(columns, Set.of("conversation"), erasedColumns(List.of(anyOfThem), List.of())))
                .isEmpty();
        PersonDataContributor clearing = store("t.reviewer_account_id IN (SELECT 1)", "reviewer_account_id=NULL");
        assertThat(unerasedColumns(
                        columns, Set.of("conversation"), erasedColumns(List.of(byOwner, clearing), List.of())))
                .isEmpty();

        assertThat(unerasedColumns(
                        columns,
                        Set.of("conversation"),
                        erasedColumns(List.of(byOwner, new DeclaringStore()), List.of())))
                .as("a registered store with its own erasure declares its columns")
                .isEmpty();
        assertThat(unerasedColumns(columns, Set.of("conversation"), erasedColumns(List.of(byOwner), List.of())))
                .as("a store that the registry does not hold erases nothing")
                .containsExactly("conversation.reviewer_account_id");
        assertThat(assignedColumns(
                        "a = (SELECT x FROM t WHERE y = 1), t.b = CASE WHEN c = 2 THEN NULL END WHERE reviewer = 1"))
                .containsExactly("a", "b");
    }

    /** Person columns of catalogued tables that something other than their catalog erases, or that erasure keeps. */
    private static final Map<String, String> PERSON_COLUMNS_OUTSIDE_THE_CATALOG = Map.of(
            "provider_event.sender",
            "The webhook or subscription of the connection. It names no person",
            "account.primary_email",
            "AccountPurger clears it on the account row, which erasure keeps as a tombstone",
            "auth_event.identity_id",
            "Erasure deletes the identity, and sfk_auth_event_identity sets this column NULL",
            "workspace.account_login",
            "The namespace of the workspace's repositories. ErasedNamespaces replaces it in a purged workspace, which"
                    + " keeps its row");

    private static final Pattern TARGET = Pattern.compile("^\\s*(?:\\w+\\.)?\"?(\\w+)\"?\\s*=");
    private static final Pattern END_OF_SET = Pattern.compile("(?i)(where|from|returning)\\b");

    /** One comparison of a column of the store's own rows with a parameter: the whole of one disjunct. */
    private static final Pattern SCOPED = Pattern.compile(
            "(?:t\\.)?\"?(\\w+)\"?\\s*(?:=\\s*(?:ANY\\s*\\(\\s*:(\\w+)\\s*\\)|:(\\w+))|IN\\s*\\(\\s*:(\\w+)\\s*\\))",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern OR = Pattern.compile("(?i)\\bOR\\b");
    private static final Pattern CASE = Pattern.compile("(?i)\\bCASE\\b");
    private static final Pattern END = Pattern.compile("(?i)\\bEND\\b");

    /** The parameters of a person's frozen scope ({@code JdbcPersonDataStore#parameters}). */
    private static final Set<String> SCOPE_PARAMETERS = Set.of(
            "account", "users", "identities", "conversations", "documents", "items", "derivedJobs", "derivedChecks");

    /** The {@code table.column} pairs that the registered stores and their catalogs erase. */
    private static Set<String> erasedColumns(List<? extends PersonDataContributor> stores, List<?> catalogs) {
        var erased = new TreeSet<String>();
        for (Object catalog : catalogs) {
            erased.addAll(declared(catalog));
            if (catalog instanceof IntegrationTables tool)
                tool.tables().forEach(table -> erased.addAll(table.erasedColumns()));
        }
        for (var store : stores) {
            erased.addAll(declared(store));
            jdbcStore(store, 3).ifPresent(jdbc -> {
                String table = storeField(jdbc, "table");
                String redaction = storeField(jdbc, "redaction");
                for (String column : assignedColumns(redaction)) erased.add(table + "." + column);
                if (redaction.isEmpty())
                    for (String column : scopedColumns(storeField(jdbc, "predicate"))) erased.add(table + "." + column);
            });
        }
        return erased;
    }

    private static List<String> declared(Object owner) {
        ErasesColumns declaration = ClassUtils.getUserClass(owner).getAnnotation(ErasesColumns.class);
        return declaration == null ? List.of() : List.of(declaration.value());
    }

    /** A store with erasure code of its own, which declares the columns that it erases. */
    @ErasesColumns("conversation.reviewer_account_id")
    private static final class DeclaringStore implements PersonDataCatalog.Store {
        @Override
        public String store() {
            return "conversation_reviewer";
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
            return 0;
        }
    }

    /**
     * The columns that the predicate selects by on their own. The store deletes every row that its predicate selects, so
     * a disjunct that is one comparison of a column with a scope parameter selects every row that names the person in
     * that column. A conjunction, a CASE, a subquery or an EXISTS can leave such a row behind, so a store that matches a
     * person that way declares its columns with {@link ErasesColumns}.
     */
    private static Set<String> scopedColumns(String predicate) {
        var columns = new TreeSet<String>();
        for (String disjunct : topLevelDisjuncts(SourceSql.normalized(predicate))) {
            var scoped = SCOPED.matcher(disjunct.strip());
            if (!scoped.matches()) continue;
            String parameter = scoped.group(2) != null
                    ? scoped.group(2)
                    : scoped.group(3) != null ? scoped.group(3) : scoped.group(4);
            if (SCOPE_PARAMETERS.contains(parameter))
                columns.add(scoped.group(1).toLowerCase(Locale.ROOT));
        }
        return columns;
    }

    /** The parts of a predicate that a top-level OR separates, each without its enclosing parentheses. */
    private static List<String> topLevelDisjuncts(String predicate) {
        String whole = withoutEnclosingParentheses(predicate.strip());
        var disjuncts = new ArrayList<String>();
        int depth = 0;
        int start = 0;
        // Transparent bounds keep the word boundary honest at the region start, so a column like author is no OR.
        var or = OR.matcher(whole).useTransparentBounds(true);
        var caseStart = CASE.matcher(whole).useTransparentBounds(true);
        var caseEnd = END.matcher(whole).useTransparentBounds(true);
        for (int index = 0; index < whole.length(); index++) {
            char next = whole.charAt(index);
            if (next == '"') {
                // A quoted identifier such as "end" or "or" is a name, never a keyword. "" escapes a quote.
                index = whole.indexOf('"', index + 1);
                if (index < 0) break;
                continue;
            }
            // A CASE expression nests like a parenthesis: an OR in one of its branches separates no disjunct.
            if (next == '(' || caseStart.region(index, whole.length()).lookingAt()) depth++;
            if (next == ')' || caseEnd.region(index, whole.length()).lookingAt()) depth--;
            if (depth == 0 && or.region(index, whole.length()).lookingAt()) {
                disjuncts.add(whole.substring(start, index));
                start = index + 2;
                index++;
            }
        }
        disjuncts.add(whole.substring(start));
        return disjuncts.stream()
                .map(disjunct -> withoutEnclosingParentheses(disjunct.strip()))
                .toList();
    }

    private static String withoutEnclosingParentheses(String sql) {
        while (sql.startsWith("(") && closingParenthesis(sql) == sql.length() - 1)
            sql = sql.substring(1, sql.length() - 1).strip();
        return sql;
    }

    private static int closingParenthesis(String sql) {
        int depth = 0;
        for (int index = 0; index < sql.length(); index++) {
            if (sql.charAt(index) == '(') depth++;
            if (sql.charAt(index) == ')' && --depth == 0) return index;
        }
        return -1;
    }

    private static JdbcPersonDataStore store(String predicate, String redaction) {
        return new JdbcPersonDataStore(
                mock(NamedParameterJdbcTemplate.class),
                new ObjectMapper(),
                "conversation",
                "conversation",
                predicate,
                "id",
                "id",
                redaction);
    }

    /** The JDBC store that a contributor is, or that it delegates to, such as a store that a wrapper fences. */
    private static Optional<JdbcPersonDataStore> jdbcStore(Object contributor, int depth) {
        if (contributor instanceof JdbcPersonDataStore store) return Optional.of(store);
        if (depth == 0) return Optional.empty();
        for (Class<?> type = contributor.getClass(); type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!PersonDataContributor.class.isAssignableFrom(field.getType())) continue;
                ReflectionUtils.makeAccessible(field);
                Object delegate = ReflectionUtils.getField(field, contributor);
                if (delegate != null) return jdbcStore(delegate, depth - 1);
            }
        }
        return Optional.empty();
    }

    /** A field of the store itself: a subclass may declare its own field of the same name. */
    private static String storeField(JdbcPersonDataStore store, String name) {
        Field field = Objects.requireNonNull(ReflectionUtils.findField(JdbcPersonDataStore.class, name));
        ReflectionUtils.makeAccessible(field);
        return (String) Objects.requireNonNull(ReflectionUtils.getField(field, store));
    }

    /**
     * The columns that a SET list assigns. The list ends at the first WHERE, FROM or RETURNING outside parentheses and
     * quotes, so a predicate or a subquery assigns nothing.
     */
    static Set<String> assignedColumns(String setList) {
        var items = new ArrayList<String>();
        var item = new StringBuilder();
        int depth = 0;
        boolean quoted = false;
        for (int index = 0; index < setList.length(); index++) {
            char next = setList.charAt(index);
            if (next == '\'') quoted = !quoted;
            if (!quoted) {
                if (next == '(') depth++;
                if (next == ')') depth--;
                boolean wordStart = index == 0 || !Character.isLetterOrDigit(setList.charAt(index - 1));
                if (depth == 0
                        && wordStart
                        && END_OF_SET
                                .matcher(setList)
                                .region(index, setList.length())
                                .lookingAt()) break;
                if (depth == 0 && next == ',') {
                    items.add(item.toString());
                    item.setLength(0);
                    continue;
                }
            }
            item.append(next);
        }
        items.add(item.toString());
        var assigned = new TreeSet<String>();
        for (String assignment : items) {
            var target = TARGET.matcher(assignment);
            if (target.find()) assigned.add(target.group(1).toLowerCase(Locale.ROOT));
        }
        return assigned;
    }

    private static List<String> unerasedColumns(Set<String> personColumns, Set<String> catalogued, Set<String> erased) {
        return personColumns.stream()
                .filter(column -> catalogued.contains(column.substring(0, column.lastIndexOf('.')))
                        && !erased.contains(column)
                        && !PERSON_COLUMNS_OUTSIDE_THE_CATALOG.containsKey(column)
                        && !NOT_A_PERSON.containsKey(column))
                .sorted()
                .toList();
    }

    @Test
    void noTableDeclaredFreeOfPersonalDataReferencesAPerson() {
        assertThat(Stream.concat(SOURCE_NAMESPACE.stream(), NOT_A_PERSON.keySet().stream()))
                .as("excepted columns that the schema still has")
                .allSatisfy(column -> assertThat(fixtureRows.queryForObject(
                                """
                                SELECT count(*) FROM pg_class t
                                JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum > 0 AND NOT a.attisdropped
                                WHERE t.relkind IN ('r', 'p') AND t.relnamespace IN""" + OwnSchemas.OIDS + "AND" + OwnSchemas.name("t") + "|| '.' || a.attname = ?",
                                Long.class,
                                column))
                        .isOne());
        assertThat(personColumns().stream()
                        .filter(column -> NOT_PERSONAL_DATA.contains(column.substring(0, column.lastIndexOf('.'))))
                        .filter(column -> !SOURCE_NAMESPACE.contains(column) && !NOT_A_PERSON.containsKey(column))
                        .toList())
                .as("person-referencing columns in tables that NOT_PERSONAL_DATA declares free of personal data")
                .isEmpty();
    }

    /** Every table in the migrated schema, mapped or native, except Liquibase's and ShedLock's bookkeeping. */
    private Set<String> tableNames() {
        return new TreeSet<>(
                fixtureRows.queryForList("""
                SELECT""" + OwnSchemas.name("c") + """
                FROM pg_class c
                WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                AND c.relkind IN ('r', 'p') AND NOT c.relispartition
                  AND c.relname NOT IN ('databasechangelog', 'databasechangeloglock', 'shedlock')
                """, String.class));
    }

    /**
     * Columns, as {@code table.column}, that may reference a person: a foreign key to an account, a
     * contributor profile, an identity or a membership's account, a name that says it holds one even
     * without a foreign key, or the source namespace. A name is a heuristic, and a key that embeds an
     * id inside a text value is invisible to it.
     */
    private Set<String> personColumns() {
        return new TreeSet<>(
                fixtureRows.queryForList("""
                SELECT""" + OwnSchemas.name("t") + """
                || '.' || a.attname
                FROM pg_class t
                JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum > 0 AND NOT a.attisdropped
                WHERE t.relnamespace IN""" + OwnSchemas.OIDS + """
                AND t.relkind IN ('r', 'p') AND NOT t.relispartition
                  AND t.relname NOT IN ('databasechangelog', 'databasechangeloglock', 'shedlock')
                  AND (a.attname ~ '(^|_)(account|user|actor|author|creator|developer|requester|owner|sender|recipient|assignee|reviewer|member|subject)(_ids?)?$'
                    OR a.attname ~ '(^|_)(login|email|ip|ip_address)$'
                    OR a.attname ~ '_by(_[a-z]+)?(_ids?)?$'
                    OR EXISTS (SELECT 1 FROM pg_constraint fk
                        JOIN pg_class parent ON parent.oid = fk.confrelid
                        JOIN LATERAL unnest(fk.conkey, fk.confkey) k(child_key, parent_key) ON true
                        JOIN pg_attribute pa ON pa.attrelid = parent.oid AND pa.attnum = k.parent_key
                        WHERE fk.contype = 'f' AND fk.conrelid = t.oid AND k.child_key = a.attnum
                          -- The organization is a part of a composite key. It names no person.
                          AND pa.attname <> 'organization_id'
                          AND (parent.relname IN ('account', 'user', 'identity')
                            OR (parent.relname = 'membership' AND pa.attname = 'account_id'))))
                """, String.class));
    }
}
