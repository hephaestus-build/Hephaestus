package de.tum.cit.aet.hephaestus.platform.tenancy;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.hibernate.SessionFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.MappingMetamodel;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.metamodel.mapping.TableDetails;
import org.hibernate.metamodel.mapping.internal.EntityCollectionPart;
import org.hibernate.persister.entity.EntityPersister;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Use physical Hibernate table names, including join tables: joins share their parent tenancy boundary.
 * Adding a table to {@link #GLOBAL_TABLES} is a security decision.
 */
@Component
public class WorkspaceScopedTables {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceScopedTables.class);
    private static final String PUBLIC_SCHEMA = "public.";
    private static final Pattern QUOTE_OR_SPACE_PATTERN = Pattern.compile("[\"'`\\s]+");

    public static final Set<String> GLOBAL_TABLES = Set.of(
            // Tenant root + identity
            "workspace",
            "workspace_slug_history",
            "workspace_slug_reservation",
            // GitHub App installations before an instance admin decides whether they get a workspace
            "provider_user",
            // Synced upstream identity (workspace linked separately via FK)
            "github.organization",
            "integration_server",
            "integration_app",
            "organization",
            "github.issue_type",
            // accounts.auth (ADR 0017) — identity is user/system-scoped, not workspace-scoped.
            // Account ↔ Workspace association lives on membership, not these tables.
            "account",
            "identity",
            "account_feature",
            "auth_event",
            "issued_jwt",
            "jwt_signing_key",
            "system_secret",
            // Instance keys that sign the provenance records of generated text.
            "provenance_signing_key",
            // Installed-client sessions and their single-use sign-in handoffs;
            // account-scoped like issued_jwt
            "client_session",
            "client_sign_in_handoff",
            // An editor host's pairing request precedes any workspace (ADR 0166). Approved, it names only the account:
            // the session it opens is a client session, which covers every team of the account.
            "host_pairing",
            // Passkey credentials, challenges, and recovery hashes belong to an account across workspaces.
            "passkey_credential",
            "passkey_challenge",
            "passkey_recovery_code",
            // GDPR Art. 20 self-service export — account-scoped, spans a principal's data
            // across workspaces.
            "account_export",
            // The profile of a person. The access boundary is the PostgreSQL owner policy.
            "learning_goal",
            "feedback_preference",
            "own_note",
            // Instance-wide rights requests and exact provider-identity controls.
            "person_data_request",
            "person_data_reply_deletion",
            // Restricted recovery facts outlive the workspace or account they identify.
            "privacy_journal",
            "privacy_journal_backup_horizon",
            "privacy_journal_prune_floor",
            // ADR 0101: pseudonymous unresolved removal identities have no workspace/person pointer.
            "provider_resource_operation",
            "identity_restriction",
            // Account-scoped consent evidence; spans workspaces
            "consent_decision",
            // Instance-scoped OAuth login providers (sign-in options); shared across all
            // workspaces
            "login_provider",
            // The public origin and the hold apply to all providers and workspaces.
            "connection_public_address",
            // Silent mode stops the sends of every workspace; one row for the instance
            "silent_mode",
            // The emergency stop of every workspace; one row for the instance
            "emergency_stop",
            // The switch of the public usage page; one row for the instance
            "public_usage_policy",
            // Who runs this server, and when its database was last restored; one row each for the instance
            "operator_statement",
            "database_restore",
            // How far the next webhook redelivery run reads back in the delivery list of the instance's one GitHub
            // App; no tenant dimension exists
            "github.webhook_redelivery_position",
            // The rollouts of this instance; no tenant dimension exists
            // Event ids and step names; each row is owned by its provider event and deleted with it.
            "provider_event_step",
            // Native-account email subscriptions are independent of workspace membership.
            "notification_subscription",
            // Instance LLM-config catalog — app_admin-owned, curated, shared across all
            // workspaces
            "llm_connection",
            // Instance-curated models behind a catalog connection; global, not
            // tenant-scoped
            "llm_model",
            // Instance model price history; global pricing authority, not tenant-scoped
            "llm_model_price",
            // Shared provider capacity and the calls in flight in it; the instance admin owns it, and every workspace
            // whose models are in a pool shares it
            "llm_call_pool",
            "llm_call_permit",
            // Product feedback goes to the instance's own repositories (ADR 0073): the destination singleton, each
            // report's filing (deleted with its product_feedback row) and account-owned sharing choices
            "product_feedback_destination",
            "product_feedback_filing",
            "product_feedback_consent",
            // llm_model_workspace_grant is deliberately absent: it carries a workspace_id,
            // so the
            // inspector watches it and its cross-tenant admin reads opt out per method
            // instead.
            // Instance LLM settings singleton (egress allowlist + BYO enable + personal purse caps); global
            "instance_llm_settings",
            // The instance model for personal conversations, one for each tier; no workspace owner
            "personal_model_assignment",
            // Instance-wide practice catalog overrides; no workspace owner
            "catalog_entry",
            "learning_catalog_entry",
            // ECB daily reference rates for display-only currency conversion; not a
            // tenant's property
            "fx_rate",
            // numeric record of corrected commit links; it spans workspaces like the shared rows it corrects
            "commit_identity_change",
            // Liquibase machinery
            "databasechangelog",
            "databasechangeloglock");

    /**
     * The provider mirror: one row per provider object, shared by every workspace that monitors it, so no row
     * carries a {@code workspace_id} (ADR 0077). A read reaches the workspace through the monitored scope, and
     * {@link WorkspaceStatementInspector} requires that read to bind the workspace.
     */
    public static final Set<String> MIRROR_TABLES = Set.of(
            "commit_contributor",
            "commit_file_change",
            "commit_identity_resolution",
            "git_commit",
            "github.comment",
            "github.deleted_item",
            "github.issue",
            "github.issue_assignee",
            "github.issue_label",
            "github.label",
            "github.milestone",
            "github.organization_member",
            "github.pull_request",
            "github.pull_request_assignee",
            "github.pull_request_commit",
            "github.pull_request_label",
            "github.repository",
            "github.repository_collaborator",
            "github.requested_reviewer",
            "github.requested_team",
            "github.review",
            "github.review_comment",
            "github.review_thread",
            "github.status_check_rollup_context",
            "github.team",
            "github.team_member",
            "github.team_repository",
            "gitlab.approval",
            "gitlab.deleted_item",
            "gitlab.discussion",
            "gitlab.group_member",
            "gitlab.issue",
            "gitlab.issue_assignee",
            "gitlab.issue_label",
            "gitlab.label",
            "gitlab.merge_request",
            "gitlab.merge_request_assignee",
            "gitlab.merge_request_commit",
            "gitlab.merge_request_label",
            "gitlab.milestone",
            "gitlab.note",
            "gitlab.pipeline_job",
            "gitlab.pipeline_test_suite",
            "gitlab.project",
            "gitlab.project_member",
            "gitlab.reviewer");

    private volatile Set<String> scopedTables = Set.of();
    private volatile Set<String> manyToManyJoinTables = Set.of();
    private volatile Map<String, Set<String>> primaryKeyColumns = Map.of();
    private volatile Map<String, Set<String>> collectionKeyColumns = Map.of();
    private volatile Map<String, Set<String>> ownedCollectionKeyColumns = Map.of();
    private final ObjectProvider<EntityManagerFactory> entityManagerFactoryProvider;

    // Hibernate customizers consume this bean while the factory is being built.
    // Resolve the factory after ApplicationReadyEvent to avoid that startup cycle.
    public WorkspaceScopedTables(ObjectProvider<EntityManagerFactory> entityManagerFactoryProvider) {
        this.entityManagerFactoryProvider = entityManagerFactoryProvider;
    }

    @InstallationJob("The Hibernate metamodel describes the whole database.")
    @EventListener(ApplicationReadyEvent.class)
    void populateFromMetamodel() {
        EntityManagerFactory entityManagerFactory = entityManagerFactoryProvider.getObject();
        SessionFactoryImplementor sf =
                entityManagerFactory.unwrap(SessionFactory.class).unwrap(SessionFactoryImplementor.class);
        MappingMetamodel metamodel = sf.getMappingMetamodel();
        Set<EntityType<?>> entities = entityManagerFactory.getMetamodel().getEntities();

        Set<String> tables = new TreeSet<>();
        Map<String, Set<String>> keys = new HashMap<>();
        for (EntityType<?> entity : entities) {
            Class<?> javaType = entity.getJavaType();
            if (javaType == null) continue;
            EntityPersister persister = metamodel.getEntityDescriptor(javaType);
            var tableDetails = persister.getMappedTableDetails();
            addIfScoped(tables, tableDetails.getTableName());
            recordPrimaryKey(keys, tableDetails);
        }
        // Many-to-many join tables + element-collection tables: physical tables with no
        // workspace_id column of their own. They inherit the parent's tenancy boundary,
        // and a bare SELECT against them leaks cross-workspace if not joined to a scoped
        // parent. Collections owned via a foreign-key column on the child entity resolve
        // to the child's own table — already added in the entity walk above.
        Set<String> joinTables = new TreeSet<>();
        Map<String, Set<String>> collectionKeys = new HashMap<>();
        Map<String, Set<String>> ownedCollectionKeys = new HashMap<>();
        metamodel.forEachCollectionDescriptor(collection -> {
            addIfScoped(tables, collection.getTableName());
            // A mirror parent can scope its own mirror collections only. A shared user or repository
            // cannot scope workspace rows that refer to it.
            String owner = tableName(
                    collection.getOwnerEntityPersister().getMappedTableDetails().getTableName());
            if (!GLOBAL_TABLES.contains(owner)
                    && (!MIRROR_TABLES.contains(owner)
                            || MIRROR_TABLES.contains(tableName(collection.getTableName())))) {
                var key = collection.getAttributeMapping().getKeyDescriptor();
                recordCollectionKey(collectionKeys, key);
                // Hibernate clears a collection by its key only from the owning side.
                if (!collection.isInverse()) recordCollectionKey(ownedCollectionKeys, key);
                recordListRowKey(keys, collection.getAttributeMapping());
            }
            // A many-to-many join table is the one shape whose rows Hibernate deletes by
            // both
            // foreign keys; the inspector allows exactly that statement, for exactly these
            // tables.
            if (collection.isManyToMany()) addIfScoped(joinTables, collection.getTableName());
        });

        // Fail-fast: zero scoped tables from a non-empty entity set means the Hibernate
        // mapping metamodel call chain regressed. A silently-empty set would turn the
        // inspector into a no-op — worst failure mode for a security control.
        if (tables.isEmpty() && !entities.isEmpty()) {
            throw new IllegalStateException("WorkspaceScopedTables populated zero scoped tables from "
                    + entities.size()
                    + " entities. Tenancy enforcement would silently disable. "
                    + "Check Hibernate MappingMetamodel API compatibility.");
        }
        // The membership view has the same boundary as membership, but no entity maps it.
        tables.add("member_view");
        tables.add("repository_connection");
        tables.add("root_actor");
        tables.add("item_actor");
        tables.add("current_item");
        tables.add("current_item_event");
        tables.add("run_usage");
        tables.add("review_subject");
        // Native SQL also reads mirror tables that have no entity or collection mapping.
        tables.addAll(MIRROR_TABLES);
        this.scopedTables = Set.copyOf(tables);
        this.manyToManyJoinTables = Set.copyOf(joinTables);
        this.primaryKeyColumns = Map.copyOf(keys);
        this.collectionKeyColumns = Map.copyOf(collectionKeys);
        this.ownedCollectionKeyColumns = Map.copyOf(ownedCollectionKeys);
        log.info(
                "WorkspaceScopedTables populated: {} workspace-scoped tables (incl. join tables)," + " {} global",
                scopedTables.size(),
                GLOBAL_TABLES.size());
    }

    /**
     * The table's complete primary key, as the physical column names the inspector will read out of
     * a WHERE clause. An entity whose key columns cannot all be named contributes nothing, so the
     * inspector's lookup comes back empty and the statement falls through to the normal check.
     */
    private static void recordPrimaryKey(Map<String, Set<String>> keys, TableDetails tableDetails) {
        String table = tableName(tableDetails.getTableName());
        if (table.isEmpty()) return;
        Set<String> columns = new HashSet<>();
        for (TableDetails.KeyColumn column : tableDetails.getKeyDetails().getKeyColumns()) {
            String name = columnName(column.getColumnName());
            if (name.isEmpty()) return;
            columns.add(name);
        }
        if (!columns.isEmpty()) keys.put(table, Set.copyOf(columns));
    }

    /**
     * The column by which Hibernate loads or clears a mapped collection: the parent's foreign key in the child or join
     * table. A composite key contributes nothing, because the single-key forms that consult this cannot name it.
     */
    private static void recordCollectionKey(Map<String, Set<String>> keys, ForeignKeyDescriptor key) {
        String table = tableName(key.getKeyTable());
        if (table.isEmpty()) return;
        List<String> columns = new ArrayList<>();
        key.getKeyPart()
                .forEachSelectable((index, selectable) -> columns.add(columnName(selectable.getSelectionExpression())));
        if (columns.size() != 1 || columns.getFirst().isEmpty()) return;
        keys.computeIfAbsent(table, _ -> new HashSet<>()).add(columns.getFirst());
    }

    /**
     * The key of one row of a mapped list of values: the parent and the place in the list. Hibernate changes and
     * removes single rows of such a table by it, and no entity names the table.
     */
    private static void recordListRowKey(Map<String, Set<String>> keys, PluralAttributeMapping list) {
        var place = list.getIndexDescriptor();
        if (place == null || list.getElementDescriptor() instanceof EntityCollectionPart) return;
        Set<String> columns = new HashSet<>();
        SelectableConsumer named = (index, selectable) -> columns.add(columnName(selectable.getSelectionExpression()));
        list.getKeyDescriptor().getKeyPart().forEachSelectable(named);
        place.forEachSelectable(named);
        if (!columns.contains(""))
            keys.putIfAbsent(tableName(list.getKeyDescriptor().getKeyTable()), Set.copyOf(columns));
    }

    /**
     * The one name of a table, for the inspector and for the sets here: unquoted, lowercase, with its schema unless that
     * is {@code public}. Two tools can have a table of the same name, so {@code gitlab.issue} never reads as
     * {@code issue}. Every quote character goes, also a stray one: a malformed name must still match its table.
     */
    static String tableName(@Nullable String rawName) {
        if (rawName == null) return "";
        String name = QUOTE_OR_SPACE_PATTERN.matcher(rawName).replaceAll("").toLowerCase(Locale.ROOT);
        return name.startsWith(PUBLIC_SCHEMA) ? name.substring(PUBLIC_SCHEMA.length()) : name;
    }

    /** A column name, unquoted and lowercase, without the table or alias before it. */
    private static String columnName(String rawName) {
        return tableName(rawName.substring(rawName.lastIndexOf('.') + 1));
    }

    private static void addIfScoped(Set<String> tables, String rawName) {
        if (rawName == null || rawName.isBlank()) return;
        String name = tableName(rawName);
        if (!GLOBAL_TABLES.contains(name)) {
            tables.add(name);
        }
    }

    /** Workspace-scoped physical table names (lowercase). Empty until ApplicationReady fires. */
    public Set<String> scopedTables() {
        return scopedTables;
    }

    /**
     * The table's complete primary-key columns per the mapping metamodel, or empty when the table
     * is unknown — before {@link ApplicationReadyEvent}, or for a table no entity maps. Empty is
     * the fail-closed answer: a caller comparing a WHERE clause against it can never conclude the
     * clause covers the whole key.
     */
    public Set<String> primaryKeyColumns(String tableName) {
        if (tableName == null) return Set.of();
        return primaryKeyColumns.getOrDefault(tableName.toLowerCase(Locale.ROOT), Set.of());
    }

    /**
     * True iff a single {@code column = ?} pins {@code tableName} to rows its caller already held: the column is the
     * table's whole primary key, or the key by which a parent in the same scope loads ({@code write} false) or clears
     * ({@code write} true) a mapped collection. Any other foreign key, such as the one a derived
     * {@code findByDeveloperId} reads, is not a key here.
     */
    public boolean isSingleKeyColumn(String tableName, String column, boolean write) {
        if (tableName == null || column == null) return false;
        String table = tableName.toLowerCase(Locale.ROOT);
        String name = column.replace("\"", "").toLowerCase(Locale.ROOT);
        var collectionKeys = write ? ownedCollectionKeyColumns : collectionKeyColumns;
        return primaryKeyColumns.getOrDefault(table, Set.of()).equals(Set.of(name))
                || collectionKeys.getOrDefault(table, Set.of()).contains(name);
    }

    /** True iff the table is a {@code @ManyToMany} join table, per the mapping metamodel. */
    public boolean isManyToManyJoinTable(String tableName) {
        return tableName != null && manyToManyJoinTables.contains(tableName.toLowerCase(Locale.ROOT));
    }

    /** True iff the table requires a {@code workspace_id} predicate on every query. */
    public boolean isScoped(String tableName) {
        return tableName != null && scopedTables.contains(tableName.toLowerCase(Locale.ROOT));
    }
}
