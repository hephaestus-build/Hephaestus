package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.PRODUCTION_SOURCES;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.architecture.ServerParts.Use;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import jakarta.persistence.Entity;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.StringEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Finds the tables of other modules that SQL reads and writes, and names the uses that must go for {@link ServerParts}. A use
 * names a table and its place: a class, or the table whose trigger runs the SQL. A further statement in the same place
 * adds none. A function counts whole for each place that calls it, also the branches that the place does not reach. Two
 * kinds differ. The database test checks the erasure steps at their owners. A higher module can call the {@link
 * #CONTRACTS} of a lower one.
 *
 * <p>It does not see:
 *
 * <ul>
 *   <li>a table name assembled at run time, and a store of {@link PersonDataCatalog} that has another name than its
 *       table
 *   <li>a table after a subquery or a function in a comma list, or in a join in parentheses
 *   <li>SQL that a function builds as text, a view, and a function that only a constraint, a policy or a default calls
 *   <li>a path in JPQL that joins without the name of the entity
 *   <li>a trigger that only the {@code prod} context of Liquibase creates, because the tests migrate without it
 * </ul>
 */
final class TableUses {
    static final String READS = "reads";
    static final String WRITES = "writes";
    /** The uses in functions, and the foreign keys, which only the migrated database shows. */
    static final String DATABASE_READS = "database-reads";

    static final String DATABASE_WRITES = "database-writes";
    static final String KEY = "key";

    static final String SHARED_ERASURE = "person_row_sweep";
    static final String ORGANIZATION_ERASURE = "finish_organization_erasure";
    private static final Set<String> ERASURES = Set.of(SHARED_ERASURE, ORGANIZATION_ERASURE);

    /**
     * The functions that a module offers to the modules above it, as a contract, and that module. A call from below counts
     * as every other call. {@link #wrongContracts} proves that a function here belongs to its module, uses only the tables
     * of that module and calls only functions that use no tables, call no other project function and run no dynamic SQL.
     */
    static final Map<String, String> CONTRACTS = Map.ofEntries(
            Map.entry("remove_organization_passkeys", "accounts"),
            Map.entry("remove_workspace_audit", "accounts"),
            Map.entry("active_instance_admin", "accounts"),
            Map.entry("account_in_current_organization", "accounts"),
            Map.entry("lock_workspace_for_purge", "organizations"),
            Map.entry("moment_is_due", "reviews"),
            Map.entry("scm_credential_is_active", "context"),
            Map.entry("release_artifacts", "context"),
            Map.entry("advance_account_authority_generation", "accounts"),
            Map.entry("person_identity_erased", "accounts"),
            Map.entry("current_owner_account", "accounts"),
            Map.entry("current_owner_workspace", "organizations"),
            Map.entry("first_host", "organizations"),
            Map.entry("workspace_in_current_organization", "organizations"),
            Map.entry("workspace_accepts_charges", "organizations"),
            Map.entry("audit_restore_hold", "accounts"),
            Map.entry("withdraw_item_actions", "context"),
            Map.entry("lock_workspace_owner", "organizations"),
            Map.entry("connection_app_available", "accounts"),
            Map.entry("server_in_workspace", "accounts"),
            Map.entry("organization_of_workspace", "organizations"),
            Map.entry("workspace_runs_practices", "organizations"),
            Map.entry("connection_in_workspace", "context"),
            Map.entry("app_login_totals", "accounts"),
            Map.entry("app_signs_in_account", "accounts"),
            Map.entry("person_matches_identity", "accounts"),
            // Bulk deletion and account erasure must also remove the agreed moment that a quiet period owns.
            Map.entry("remove_owned_moment", "reviews"),
            Map.entry("board_accepts_feedback", "reviews"),
            Map.entry("finding_remains", "reviews"),
            Map.entry("finding_recorded_at", "reviews"),
            Map.entry("moment_due_at", "reviews"),
            Map.entry("person_moments", "reviews"),
            Map.entry("erase_person_moments", "reviews"),
            Map.entry("sweep_admitted", "accounts"));

    static final String ADVICE = "A module uses only its own tables. Use or add an interface of the owner"
            + " (docs/contributor/system-design.mdx)";

    private static final Pattern KEYWORD = Pattern.compile(
            "\\b(delete(?: from)?|insert(?: into)?|merge into|truncate(?: table)?|lock table|update(?: versioned)?|from|join|using) ",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> READING = Set.of("from", "join", "using", "lock table");
    /** One item of a list, with the word before its point, quoted or not, its alias and the comma before the next. */
    private static final Pattern LISTED_TABLE = Pattern.compile(
            "\\s*(?:only\\s+)?(?:\"?([a-z_][a-z0-9_]*)\"?\\s*\\.\\s*)?\"?([a-z_][a-z0-9_]*)\"?"
                    + "(?:\\s+(?:as\\s+)?(?!on\\b|where\\b|set\\b|using\\b)[a-z_][a-z0-9_]*)?(\\s*,)?",
            Pattern.CASE_INSENSITIVE);
    /**
     * The schemas whose tables have no schema in their name here. The table of a tool has one, as {@code gitlab.issue}.
     * Another word before the point is an alias: JPQL joins a field of an entity that way. The alias and the field can
     * both have the name of a table.
     */
    private static final Set<String> SCHEMAS = Set.of("public", "lifecycle_private");
    /** The schemas of a module. Each other schema with a name belongs to a tool. {@link TableOwners} names their owners. */
    private static final Set<String> MODULE_SCHEMAS = Set.of("reviews");
    /** Row locks, conflict clauses and trigger events name the word but update no table that follows. */
    private static final Pattern NO_UPDATE =
            Pattern.compile("\\b(?:for|no key|do|before|after|or|on) $", Pattern.CASE_INSENSITIVE);

    private static final Pattern DISTINCT = Pattern.compile("\\bdistinct $", Pattern.CASE_INSENSITIVE);
    private static final Pattern SQL = Pattern.compile(
            "\\b(?:SELECT|INSERT|UPDATE|DELETE|WITH|FROM|JOIN|INTO|LOCK|MERGE|TRUNCATE|TABLE)\\b",
            Pattern.CASE_INSENSITIVE);

    // A phrase such as "from workspace" in prose is not a statement. A fragment may start with FROM.
    static final Pattern STATEMENT = Pattern.compile(
            "(?i:\\b(?:select|insert|delete|with|merge|truncate)\\b|^[ (]*(?:from|join|update|lock|into|table)\\b)|\\b(?:FROM|JOIN|UPDATE|LOCK|INTO)\\b");

    private static final Pattern CALL =
            Pattern.compile("(?:\"((?:[^\"]|\"\")+)\"|\\b([a-zA-Z_][a-zA-Z0-9_$]*))\\s*\\(");
    private static final Pattern EXECUTE = Pattern.compile("\\bexecute\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TABLE_STATEMENT = Pattern.compile("\\btable\\b", Pattern.CASE_INSENSITIVE);

    private TableUses() {}

    private record PublishedView(String owner, Set<String> readers) {}

    private static final Map<String, PublishedView> VIEWS = Map.ofEntries(
            Map.entry(
                    "account_view",
                    new PublishedView("accounts", Set.of("context", "mentoring", "organizations", "reviews"))),
            Map.entry("active_connection", new PublishedView("context", Set.of("mentoring"))),
            Map.entry("artifact_contribution", new PublishedView("context", Set.of("reviews"))),
            Map.entry("current_item", new PublishedView("context", Set.of("mentoring", "reviews"))),
            Map.entry("current_item_event", new PublishedView("context", Set.of("reviews"))),
            Map.entry("finding_entry_view", new PublishedView("reviews", Set.of("mentoring"))),
            Map.entry("finding_version_view", new PublishedView("reviews", Set.of("mentoring"))),
            Map.entry(
                    "integration_server_view",
                    new PublishedView("accounts", Set.of("context", "mentoring", "reviews"))),
            Map.entry("item_connection_view", new PublishedView("context", Set.of("reviews"))),
            Map.entry("item_event_view", new PublishedView("context", Set.of("reviews"))),
            Map.entry("learning_entry_version_view", new PublishedView("learning", Set.of("reviews"))),
            Map.entry("learning_entry_view", new PublishedView("learning", Set.of("reviews"))),
            Map.entry("member_view", new PublishedView("organizations", Set.of("context", "mentoring", "plans"))),
            Map.entry(
                    "person_view",
                    new PublishedView("accounts", Set.of("context", "mentoring", "organizations", "reviews"))),
            Map.entry("provider_user_view", new PublishedView("context", Set.of("reviews"))),
            Map.entry("review_subject", new PublishedView("reviews", Set.of("mentoring"))),
            Map.entry("run_usage", new PublishedView("ai", Set.of("reviews"))),
            Map.entry("scm_item_row", new PublishedView("context", Set.of("context"))),
            Map.entry("scm_place_row", new PublishedView("context", Set.of("context"))),
            Map.entry("scm_review_parent", new PublishedView("context", Set.of("context"))),
            Map.entry("scm_work_participant", new PublishedView("context", Set.of("context"))),
            Map.entry("scm_work_row", new PublishedView("context", Set.of("context"))),
            Map.entry("standing_link_view", new PublishedView("accounts", Set.of("context", "reviews"))),
            Map.entry("workspace_directory", new PublishedView("organizations", Set.of("ai", "context", "mentoring"))),
            Map.entry("workspace_standing", new PublishedView("organizations", Set.of("context"))));

    /** A table that a statement names, and whether the statement changes it. */
    record Named(String table, boolean written) {}

    /**
     * The owner of each table.
     *
     * @param tables a type or a package of the module that owns each table, below the base package
     * @param entities the table of each entity name in JPQL
     */
    record Schema(Map<String, String> tables, Map<String, String> entities) {
        static Schema of(ApplicationModules modules, Iterable<JavaClass> classes) {
            var tables = new TreeMap<String, String>();
            TableOwners.byTable(modules).forEach((table, owner) -> tables.put(table, BASE_PACKAGE + "." + owner));
            VIEWS.forEach((view, published) -> tables.put(view, BASE_PACKAGE + "." + published.owner()));
            var entities = new TreeMap<String, String>();
            for (JavaClass type : classes) {
                if (!type.isAnnotatedWith(Entity.class)) continue;
                String table = TableOwners.table(type);
                tables.put(table, type.getName());
                String name = type.getAnnotationOfType(Entity.class).name();
                entities.put(name.isEmpty() ? type.getSimpleName() : name, table);
            }
            return new Schema(tables, entities);
        }
    }

    /** A provider may hold its own grants. Only the framework can read the credentials of a connection. */
    static Set<String> protectedTablesIn(String sql) {
        var protectedTables =
                Set.of("connection", "login_provider", "loginprovider", "jwt_signing_key", "jwtsigningkey");
        return tables(sql, protectedTables).stream().map(Named::table).collect(Collectors.toSet());
    }

    /** The tables that normalized SQL names. */
    static Set<Named> tables(String sql, Set<String> known) {
        return named(sql, name -> table(name, known));
    }

    private static String table(String name, Set<String> known) {
        String table = name.toLowerCase(Locale.ROOT);
        return known.contains(table) ? table : "";
    }

    /** The tables of the entities that normalized JPQL names. An entity name is case-sensitive. */
    static Set<Named> entities(String jpql, Map<String, String> tables) {
        return named(jpql, name -> tables.getOrDefault(name, ""));
    }

    private static Set<Named> named(String sql, Function<String, String> tableOf) {
        var found = new HashSet<Named>();
        Matcher keywords = KEYWORD.matcher(sql);
        Matcher listed = LISTED_TABLE.matcher(sql);
        while (keywords.find()) {
            String keyword = keywords.group(1).toLowerCase(Locale.ROOT);
            String before = sql.substring(Math.max(0, keywords.start() - 12), keywords.start());
            if (keyword.startsWith("update") && NO_UPDATE.matcher(before).find()) continue;
            if (keyword.equals("from") && DISTINCT.matcher(before).find()) continue;
            int from = keywords.end();
            boolean more = true;
            while (more && listed.region(from, sql.length()).lookingAt()) {
                String schema = listed.group(1);
                boolean bare = schema == null || SCHEMAS.contains(schema.toLowerCase(Locale.ROOT));
                String table = tableOf.apply(bare ? listed.group(2) : schema + "." + listed.group(2));
                if (!table.isEmpty()) found.add(new Named(table, !READING.contains(keyword)));
                more = listed.group(3) != null;
                from = listed.end();
            }
        }
        return found;
    }

    /**
     * The table of each store whose table moved to the schema of its tool. A store keeps its id, because erasures that
     * are frozen and receipts name it.
     */
    static final Map<String, String> MOVED_STORE_TABLES = Map.ofEntries(
            Map.entry("slack_monitored_channel", "slack.channel"),
            Map.entry("slack_thread", "slack.thread"),
            Map.entry("slack_message", "slack.message"),
            Map.entry("slack_channel_consent_event", "slack.channel_consent_event"),
            Map.entry("slack_participant_consent", "slack.participant_consent"),
            Map.entry("slack_channel_member", "slack.channel_member"),
            Map.entry("slack_team_member", "slack.team_member"),
            Map.entry("slack_direct_message_grant", "slack.direct_message_grant"),
            Map.entry("figma_file_author", "figma.file"),
            Map.entry("outline_document", "outline.document"),
            Map.entry("outline_comment", "outline.comment"),
            Map.entry("outline_document_collaborator", "outline.document_collaborator"),
            Map.entry("outline_revision", "outline.revision"));

    /**
     * The SQL and JPQL of each top-level production class: its string literals, and the compiled value of each query
     * annotation, because a constant in an annotation is whole only there. Each store of {@link PersonDataCatalog} that
     * names a table counts as a write to it, because its contributor builds the SQL from an argument.
     */
    static Map<String, List<String>> statements(Iterable<JavaClass> classes) throws IOException {
        return statements(classes, source -> true, STATEMENT);
    }

    private static Map<String, List<String>> statements(
            Iterable<JavaClass> classes, Predicate<Path> include, Pattern keyword) throws IOException {
        var statements = new TreeMap<String, List<String>>();
        for (Path root : PRODUCTION_SOURCES) {
            try (var paths = Files.walk(root)) {
                for (Path source :
                        paths.filter(path -> path.toString().endsWith(".java")).toList()) {
                    if (!include.test(root.relativize(source))) continue;
                    String type =
                            root.relativize(source).toString().replace('/', '.').replaceAll("\\.java$", "");
                    statements.put(
                            type,
                            new ArrayList<>(
                                    SourceSql.statements(SourceSql.withoutQueryAnnotations(Files.readString(source)))
                                            .stream()
                                            .filter(text ->
                                                    keyword.matcher(text).find())
                                            .toList()));
                }
            }
        }
        var stores = PersonalDataInventoryArchTest.storesByCatalog();
        for (JavaClass type : classes) {
            var sql = statements.get(type.getName().replaceAll("\\$.*", ""));
            if (sql == null) continue;
            sql.addAll(compiledStatements(type, keyword));
            type.getMethods().forEach(method -> sql.addAll(SourceSql.annotationSql(method, false)));
            if (type.isAssignableTo(PersonDataCatalog.class)
                    && !type.isInterface()
                    && !type.getModifiers().contains(JavaModifier.ABSTRACT))
                for (String store : Objects.requireNonNull(stores.get(type.getName()), type.getName()))
                    sql.add("DELETE FROM " + MOVED_STORE_TABLES.getOrDefault(store, store));
        }
        return statements;
    }

    /** javac joins constant expressions before it writes them into the caller's class file. */
    static List<String> compiledStatements(JavaClass type, Pattern keyword) throws IOException {
        var statements = new ArrayList<String>();
        try (var bytes = type.getSource().orElseThrow().getUri().toURL().openStream()) {
            for (var entry : ClassFile.of().parse(bytes.readAllBytes()).constantPool()) {
                if (entry instanceof StringEntry text
                        && SQL.matcher(text.stringValue()).find()) {
                    String normalized = SourceSql.normalized(text.stringValue());
                    if (keyword.matcher(normalized).find()) statements.add(normalized);
                }
            }
        }
        return statements;
    }

    /** A tool must not read or change credentials, even when the module that stores them is open. */
    static Set<Use> toolCredentialUses(Iterable<JavaClass> classes) throws IOException {
        var queries = statements(classes, path -> !ProviderAdapters.tool(path).isEmpty(), SQL);
        var refused = new HashSet<Use>();
        queries.forEach((type, statements) -> {
            for (String text : statements) {
                for (String table : protectedTablesIn(text)) refused.add(new Use(type, table));
            }
        });
        return refused;
    }

    /** What the SQL of each class reads and writes, by kind. */
    static Map<String, Set<Use>> inSource(Map<String, List<String>> statements, Schema schema) {
        var reads = new HashSet<Use>();
        var writes = new HashSet<Use>();
        statements.forEach((type, texts) -> {
            for (String text : texts) {
                // A name that an entity has in this case is that entity, and its table can have another schema.
                var named = new HashSet<>(named(
                        text,
                        name -> schema.entities().containsKey(name)
                                ? ""
                                : table(name, schema.tables().keySet())));
                named.addAll(entities(text, schema.entities()));
                named.forEach(table -> (table.written() ? writes : reads).add(new Use(type, table.table())));
            }
        });
        return Map.of(READS, reads, WRITES, writes);
    }

    /**
     * What each trigger, and each class that calls a function, reads and writes in functions, also in the functions
     * that those call. It stops at a contract of a lower module.
     *
     * @param triggers the functions that the triggers of each table run
     * @param bodies the source of each function
     * @param contracts the module that offers each function to the modules above it, as {@link #CONTRACTS}
     */
    static Map<String, Set<Use>> inFunctions(
            Map<String, Set<String>> triggers,
            Map<String, String> bodies,
            Map<String, List<String>> statements,
            Map<String, String> contracts,
            ServerParts modules,
            Schema schema) {
        var normalized = new TreeMap<String, String>();
        bodies.forEach((name, body) -> normalized.put(name, SourceSql.normalized(body)));
        ERASURES.forEach(normalized::remove);
        var roots = new TreeMap<String, Set<String>>(triggers);
        statements.forEach((type, texts) -> {
            var called = new TreeSet<String>();
            texts.forEach(text -> called.addAll(calls(text, bodies.keySet())));
            if (!called.isEmpty()) roots.put(type, called);
        });
        var reads = new HashSet<Use>();
        var writes = new HashSet<Use>();
        roots.forEach((place, functions) -> {
            String module =
                    modules.moduleOf(schema.tables().getOrDefault(place, place)).orElse("");
            var open = new ArrayList<>(functions);
            var seen = new HashSet<>(functions);
            while (!open.isEmpty()) {
                String function = open.removeLast();
                String owner = contracts.get(function);
                if (owner != null && modules.isBelow(owner, module)) continue;
                String body = normalized.getOrDefault(function, "");
                for (String called : calls(body, bodies.keySet())) if (seen.add(called)) open.add(called);
                for (Named table : tables(body, schema.tables().keySet()))
                    (table.written() ? writes : reads).add(new Use(place, table.table()));
            }
        });
        return Map.of(DATABASE_READS, reads, DATABASE_WRITES, writes);
    }

    /**
     * The contracts that hide more than the tables of their own module: one that is gone, that names a table of another
     * module, or that calls a function that can access other data.
     */
    static Set<String> wrongContracts(
            Map<String, String> contracts, Map<String, String> bodies, ServerParts modules, Schema schema) {
        var wrong = new TreeSet<String>();
        var owners = functionTables(schema);
        contracts.forEach((function, owner) -> {
            String body = SourceSql.normalized(bodies.getOrDefault(function, ""));
            var called = calls(body, bodies.keySet());
            var tables = tables(body, owners.keySet());
            boolean own = tables.stream()
                    .allMatch(table -> modules.ownerOf(owners.getOrDefault(table.table(), ""))
                            .filter(owner::equals)
                            .isPresent());
            if (tables.isEmpty()
                    || !own
                    || EXECUTE.matcher(body).find()
                    || called.stream().anyMatch(name -> !isLeaf(bodies.getOrDefault(name, ""), bodies.keySet())))
                wrong.add(function);
        });
        return wrong;
    }

    private static boolean isLeaf(String body, Set<String> functions) {
        String sql = SourceSql.normalized(body);
        return !sql.isBlank()
                && !EXECUTE.matcher(sql).find()
                && !TABLE_STATEMENT.matcher(sql).find()
                && named(sql, name -> name).isEmpty()
                && calls(sql, functions).isEmpty();
    }

    private static Map<String, String> functionTables(Schema schema) {
        var owners = new TreeMap<>(schema.tables());
        // OwnSchemas excludes the private admission key and the deferred export queue from the application catalog.
        owners.put("sweep_key", BASE_PACKAGE + ".accounts");
        owners.put("export_expiry_queue", BASE_PACKAGE + ".accounts");
        return owners;
    }

    /** Count direct table access even when no Java query calls the function. Published views have their own border. */
    static Set<String> acrossModules(
            Map<String, String> bodies, Map<String, Set<String>> triggers, ServerParts modules, Schema schema) {
        var owners = functionTables(schema);
        owners.keySet().removeAll(VIEWS.keySet());
        var wrong = new TreeSet<String>();
        var users = new TreeMap<String, Set<String>>();
        bodies.forEach((name, body) -> {
            var used = new TreeSet<String>();
            for (Named use : tables(SourceSql.normalized(body), owners.keySet()))
                used.add(modules.ownerOf(owners.getOrDefault(use.table(), "")).orElseThrow());
            if (used.size() > 1) wrong.add(name + " -> " + used);
            users.put(name, used);
        });
        triggers.forEach((table, functions) -> {
            String owner = modules.ownerOf(owners.getOrDefault(table, "")).orElseThrow();
            for (String name : functions) {
                var used = users.getOrDefault(name, Set.of());
                if (!used.isEmpty() && !used.equals(Set.of(owner))) wrong.add(table + " -> " + name + " -> " + used);
            }
        });
        return wrong;
    }

    record Erasure(Set<String> steps, Set<String> organizationWrites, Set<String> violations) {}

    /** Only the two entry points may call a private step. Neither entry point may name a table. */
    static Erasure erasure(
            Map<String, String> bodies, Map<String, String> contracts, ServerParts modules, Schema schema) {
        var owners = functionTables(schema);
        var steps = new TreeSet<String>();
        var writes = new TreeSet<String>();
        var wrong = new TreeSet<String>();
        for (String entry : ERASURES) {
            String body = SourceSql.normalized(bodies.getOrDefault(entry, ""));
            var called = calls(body, bodies.keySet());
            if (!tables(body, owners.keySet()).isEmpty()
                    || EXECUTE.matcher(body).find()
                    || called.stream().noneMatch(name -> name.startsWith("erasure_"))) wrong.add(entry);
            for (String name : called) {
                String step = SourceSql.normalized(bodies.getOrDefault(name, ""));
                if (!name.startsWith("erasure_")) {
                    // wrongContracts checks the tables of each published function.
                    if (!contracts.containsKey(name) && !isLeaf(step, bodies.keySet())) wrong.add(name);
                    continue;
                }
                steps.add(name);
                var used = tables(step, owners.keySet());
                if (used.isEmpty()
                        || EXECUTE.matcher(step).find()
                        || !calls(step, bodies.keySet()).isEmpty()) wrong.add(name);
                for (Named use : used) {
                    var owner = modules.ownerOf(owners.getOrDefault(use.table(), ""));
                    if (owner.isEmpty() || !name.startsWith("erasure_" + owner.orElseThrow() + "_"))
                        wrong.add(name + " -> " + use.table());
                    if (entry.equals(ORGANIZATION_ERASURE) && use.written()) writes.add(use.table());
                }
            }
        }
        bodies.forEach((name, body) -> {
            if (name.startsWith("erasure_") && !steps.contains(name)) wrong.add(name);
            if (!ERASURES.contains(name)
                    && !calls(SourceSql.normalized(body), steps).isEmpty()) wrong.add(name);
        });
        return new Erasure(steps, writes, wrong);
    }

    private static Set<String> calls(String sql, Set<String> functions) {
        var calls = new TreeSet<String>();
        Matcher call = CALL.matcher(sql);
        while (call.find()) {
            String quoted = call.group(1);
            String name = quoted == null ? call.group(2).toLowerCase(Locale.ROOT) : quoted.replace("\"\"", "\"");
            if (functions.contains(name)) calls.add(name);
        }
        return calls;
    }

    /** Only the owner may read or write its tables. A named reader can also read a published view. A foreign key can also point to a lower module. */
    static Map<String, Map<String, Set<Use>>> refused(
            Map<String, ? extends Collection<Use>> uses, ServerParts modules, Schema schema) {
        var refused = new TreeMap<String, Map<String, Set<Use>>>();
        uses.forEach((kind, places) -> {
            for (Use use : places) {
                String module = modules.moduleOf(schema.tables().getOrDefault(use.user(), use.user()))
                        .orElse("");
                String owner = modules.moduleOf(schema.tables().getOrDefault(use.used(), ""))
                        .orElse("");
                if (module.isEmpty() || owner.isEmpty() || module.equals(owner)) continue;
                var view = VIEWS.get(use.used());
                if (view != null
                        && view.owner().equals(owner)
                        && (kind.equals(READS) || kind.equals(DATABASE_READS))
                        && view.readers().contains(module)
                        && modules.isBelow(owner, module)) continue;
                if (kind.equals(KEY) && modules.isBelow(owner, module)) continue;
                refused.computeIfAbsent(module, key -> new TreeMap<>())
                        .computeIfAbsent(owner + " " + use.used() + " " + kind, key -> new TreeSet<>())
                        .add(use);
            }
        });
        return refused;
    }

    /**
     * The uses across the border of the platform, by kind: its own code or a trigger or a key of its tables uses a table of a
     * module, or a module writes a table of the platform.
     */
    static Map<String, Set<Use>> acrossPlatform(
            Map<String, ? extends Collection<Use>> uses, ServerParts modules, Schema schema) {
        var across = new TreeMap<String, Set<Use>>();
        uses.forEach((kind, places) -> {
            for (Use use : places) {
                boolean fromModule = modules.moduleOf(schema.tables().getOrDefault(use.user(), use.user()))
                        .isPresent();
                boolean ofModule = modules.moduleOf(schema.tables().getOrDefault(use.used(), ""))
                        .isPresent();
                if (fromModule ? !ofModule && writes(kind) : ofModule)
                    across.computeIfAbsent(kind, key -> new TreeSet<>()).add(use);
            }
        });
        return across;
    }

    /**
     * The uses of a tool's table, as {@code gitlab.issue}, outside that tool: by a class outside its {@code integrations}
     * folder, or by a key of a table in another schema. The tables that every tool shares are in {@code public}.
     */
    static Set<Use> outsideItsTool(String kind, Collection<Use> uses) {
        var outside = new TreeSet<Use>();
        for (Use use : uses) {
            int point = use.used().indexOf('.');
            if (point < 0) continue;
            String tool = use.used().substring(0, point);
            if (MODULE_SCHEMAS.contains(tool)) continue;
            if (tool.equals("git") && connectsToGit(kind, use)) continue;
            if (!use.user().startsWith(tool + ".") && !use.user().contains(".integrations." + tool + "."))
                outside.add(use);
        }
        return outside;
    }

    /** A host joins its work to Git. Only Git writes its tables. No hosting key can point at a person. */
    private static boolean connectsToGit(String kind, Use use) {
        if (kind.equals(KEY)) {
            return switch (use.used()) {
                case "git.repository" ->
                    Set.of("github.repository", "gitlab.project").contains(use.user());
                case "git.commit" ->
                    Set.of("github.commit", "github.pull_request_commit", "gitlab.merge_request_commit")
                            .contains(use.user());
                default -> false;
            };
        }
        return kind.equals(READS)
                && (use.user().contains(".context.integrations.github.")
                        || use.user().contains(".context.integrations.gitlab."))
                && Set.of("git.repository", "git.commit", "git.actor", "git.commit_actor", "git.actor_account")
                        .contains(use.used());
    }

    /** Pin the caller as well as the table. A second reader of the same table is a new use. */
    static Set<String> violations(Map<String, Map<String, Set<Use>>> refused) {
        var lines = new TreeSet<String>();
        refused.forEach((module, targets) -> targets.forEach((target, uses) ->
                uses.forEach(use -> lines.add(use.user().replace(BASE_PACKAGE + ".", "") + " -> " + target))));
        return lines;
    }

    private static boolean writes(String kind) {
        return kind.equals(WRITES) || kind.equals(DATABASE_WRITES);
    }
}
