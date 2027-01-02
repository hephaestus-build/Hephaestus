package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.ModelSettingsDataCatalog;
import de.tum.cit.aet.hephaestus.architecture.ServerParts.Use;
import de.tum.cit.aet.hephaestus.architecture.TableUses.Named;
import de.tum.cit.aet.hephaestus.architecture.TableUses.Schema;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

@Tag("architecture")
class TableUsesTest {
    private static final ServerParts MODULES = ServerParts.parse(List.of(
            "platform\t-\tplatform",
            "accounts\tplatform\taccounts",
            "learning\tplatform accounts\tlearning",
            "mentoring\tplatform accounts learning\tmentoring"));

    private static final Schema SCHEMA = new Schema(
            Map.of(
                    "account", name("accounts.Account"),
                    "learning_entry", name("learning"),
                    "board_feedback", name("mentoring.BoardFeedback"),
                    "answer", name("mentoring.Answer"),
                    "shedlock", name("platform")),
            Map.of("Account", "account", "BoardFeedback", "board_feedback"));

    @Test
    void shouldTellAReadFromAWrite() {
        assertThat(tables("INSERT INTO account (id) SELECT id FROM learning_entry e, board_feedback f"))
                .containsExactlyInAnyOrder(written("account"), read("learning_entry"), read("board_feedback"));
        assertThat(tables("SELECT f FROM board_feedback f JOIN f.learning_entry e"))
                .as("a field with the name of a table")
                .containsExactly(read("board_feedback"));
        assertThat(tables("SELECT 1 FROM learning_entry account JOIN account.author a"))
                .as("an alias with the name of a table")
                .containsExactly(read("learning_entry"));
        assertThat(tables("SELECT 1 FROM pg_catalog.pg_class c, account a"))
                .as("a table after one of another schema")
                .containsExactly(read("account"));
        assertThat(TableUses.tables(
                        "INSERT INTO gitlab.issue SELECT i FROM issue i JOIN \"github\".\"issue\" g",
                        Set.of("issue", "gitlab.issue", "github.issue")))
                .as("three tables with one name")
                .containsExactlyInAnyOrder(written("gitlab.issue"), read("issue"), read("github.issue"));
        assertThat(tables("DELETE FROM \"public\".\"account\" USING learning_entry"))
                .containsExactlyInAnyOrder(written("account"), read("learning_entry"));
        assertThat(Stream.of(
                                "UPDATE ONLY account SET x = 1",
                                "MERGE INTO account a",
                                "BEGIN TRUNCATE TABLE account; END")
                        .flatMap(sql -> tables(sql).stream()))
                .hasSize(3)
                .containsOnly(written("account"));
        assertThat(Stream.of(
                                "DELETE BoardFeedback f WHERE f.id = 1",
                                "INSERT BoardFeedback (id) VALUES (1)",
                                "UPDATE VERSIONED BoardFeedback f")
                        .flatMap(jpql -> TableUses.entities(jpql, SCHEMA.entities()).stream()))
                .as("HQL needs no FROM and no INTO")
                .hasSize(3)
                .containsOnly(written("board_feedback"));
        assertThat(tables("LOCK TABLE account IN SHARE MODE")).containsExactly(read("account"));
        assertThat(tables("SELECT 1 WHERE a IS DISTINCT FROM account FOR UPDATE board_feedback"))
                .isEmpty();
    }

    @Test
    void shouldFindATableInEveryFormOfSql() {
        String source = """
            class Fixture {
                @Query(value = "SELECT * FROM in_annotation WHERE id IN (SELECT 1)", // an open ( in a comment
                       nativeQuery = true)
                List<Long> annotated();
                // jdbc.update("DELETE FROM in_comment WHERE id = 1"): a comment runs no SQL.
                String escaped = \"""
                        ends only here: \\\""" Use @Query(
                        \""";
                String hint = "Use @Query(";
                void later() { jdbc.query("SELECT '--' AS separator, x.* FROM after_literal x"); }
                void joined() { jdbc.update("DELETE FROM /* rows of a person */ " + "after_join WHERE id = ?", 1); }
                String block = \"""
                        SELECT 1 FROM first r, second x -- a comment FROM in_sql_comment
                        JOIN after_comment e ON true
                        \""";
            }
            """;
        assertThat(named(SourceSql.statements(SourceSql.withoutQueryAnnotations(source))))
                .as("the annotation is read from the compiled class, not from the source")
                .containsExactlyInAnyOrder(
                        read("after_literal"),
                        written("after_join"),
                        read("first"),
                        read("second"),
                        read("after_comment"));
        assertThat(named(annotationSql(ConstantQueries.class)))
                .containsExactlyInAnyOrder(
                        read("after_constant"),
                        read("in_count"),
                        read("after_dashes"),
                        read("after_dollar_quote"),
                        read("after_identifier"));
    }

    private static final class Queries {
        private static final String PREFERENCE = "feedback_preference";

        static List<String> reads() {
            return List.of(
                    "SELECT * FROM plan_goal",
                    "select * from own_note",
                    "select * FrOm \"public\".\"" + PREFERENCE + "\"",
                    "select * from notification_subscription");
        }
    }

    @Test
    void shouldCheckFoldedStatementsAndQuotedNamesInTheCallingModule() throws IOException {
        var statements = TableUses.compiledStatements(
                HephaestusArchitectureTest.classesWithTests.get(Queries.class), TableUses.STATEMENT);
        assertThat(statements).containsAll(Queries.reads());
        var schema = new Schema(
                Map.of(
                        "plan_goal",
                        name("plans"),
                        "own_note",
                        name("profile"),
                        "feedback_preference",
                        name("profile"),
                        "notification_subscription",
                        name("notifications")),
                Map.of());
        var uses = TableUses.inSource(Map.of(name("notifications.subscriptions.Reader"), statements), schema);
        assertThat(TableUses.violations(TableUses.refused(uses, ServerParts.read(), schema)))
                .containsExactlyInAnyOrder(
                        "notifications.subscriptions.Reader -> plans plan_goal reads",
                        "notifications.subscriptions.Reader -> profile own_note reads",
                        "notifications.subscriptions.Reader -> profile feedback_preference reads");
    }

    @Test
    void shouldFindAnEntityInEveryFormOfJpql() {
        var entities = Map.of("Review", "review", "Result", "result", "BoardFeedback", "board_feedback");
        assertThat(annotationSql(EntityQueries.class).stream()
                        .map(jpql -> TableUses.entities(jpql, entities))
                        .toList())
                .as("a list, a join on a condition, a subquery, a bulk change and a count query; never a path")
                .containsExactlyInAnyOrder(
                        Set.of(read("board_feedback"), read("review"), read("result")),
                        Set.of(written("board_feedback"), read("result")),
                        Set.of(read("board_feedback")),
                        Set.of(read("review"), read("result")));
        assertThat(SourceSql.statements("entities.createQuery(\"SELECT r FROM \" + \"Review r\", Review.class)"))
                .as("a query that an entity manager creates")
                .singleElement()
                .satisfies(
                        jpql -> assertThat(TableUses.entities(jpql, entities)).containsExactly(read("review")));
    }

    @Test
    void shouldTellAnEntityFromATableOfAnotherModuleWithItsName() {
        var schema = new Schema(
                Map.of("organization", name("organizations"), "github.organization", name("context")),
                Map.of("Organization", "github.organization"));
        String reader = name("context.Reader");
        assertThat(TableUses.inSource(Map.of(reader, List.of("SELECT o FROM Organization o")), schema)
                        .get(TableUses.READS))
                .containsExactly(new Use(reader, "github.organization"));
        assertThat(TableUses.inSource(Map.of(reader, List.of("SELECT id FROM organization")), schema)
                        .get(TableUses.READS))
                .containsExactly(new Use(reader, "organization"));
    }

    @Test
    void shouldRefuseAWriteInBothDirectionsAndAReadAgainstTheOrder() {
        assertThat(source("mentoring.A", "UPDATE account SET x = 1", "SELECT a FROM Account a"))
                .as("both reads and writes need a published entry")
                .isEqualTo(Map.of("mentoring", Map.of("accounts account writes", 1, "accounts account reads", 1)));
        assertThat(source("accounts.A", "DELETE FROM board_feedback WHERE id = 1", "SELECT f FROM BoardFeedback f"))
                .isEqualTo(Map.of(
                        "accounts", Map.of("mentoring board_feedback writes", 1, "mentoring board_feedback reads", 1)));
        assertThat(source("mentoring.A", "SELECT * FROM learning_entry"))
                .as("a lower module")
                .isEqualTo(Map.of("mentoring", Map.of("learning learning_entry reads", 1)));
        assertThat(source("mentoring.A", "SELECT * FROM board_feedback, shedlock"))
                .isEmpty();
    }

    @Test
    void shouldLimitViewAccessToNamedReadersAndKeepTheTablePrivate() {
        var schema = new Schema(Map.of("account_view", name("accounts"), "account", name("accounts")), Map.of());
        var allowed = new ServerParts.Use(name("mentoring.A"), "account_view");
        var other = new ServerParts.Use(name("learning.A"), "account_view");
        var table = new ServerParts.Use(name("mentoring.A"), "account");
        var uses = Map.of(
                TableUses.READS, List.of(allowed, other, table),
                TableUses.DATABASE_READS, List.of(allowed, other),
                TableUses.WRITES, List.of(allowed));
        assertThat(TableUses.violations(TableUses.refused(uses, MODULES, schema)))
                .containsExactlyInAnyOrder(
                        "learning.A -> accounts account_view reads",
                        "learning.A -> accounts account_view database-reads",
                        "mentoring.A -> accounts account reads",
                        "mentoring.A -> accounts account_view writes");
    }

    @Test
    void shouldRefuseContextReadingWorkspaceRows() {
        var modules = ServerParts.parse(List.of("organizations\t-\torganizations", "context\torganizations\tcontext"));
        var schema = new Schema(
                Map.of("workspace", name("organizations.workspaces"), "membership", name("organizations.workspaces")),
                Map.of("Workspace", "workspace"));
        var uses = TableUses.inSource(
                Map.of(
                        name("context.entities.Query"),
                        List.of(
                                "SELECT w FROM Workspace w",
                                "SELECT 1 FROM item i JOIN public.membership m ON m.workspace_id = i.workspace_id")),
                schema);
        assertThat(sizes(TableUses.refused(uses, modules, schema)))
                .isEqualTo(Map.of(
                        "context", Map.of("organizations workspace reads", 1, "organizations membership reads", 1)));
    }

    @Test
    void shouldGiveNoTableOrClassAccessThroughATenancyKey() throws IOException {
        var modules = ServerParts.read();
        var schema = new Schema(
                Map.of(
                        "organization",
                        name("organizations.organization"),
                        "workspace",
                        name("organizations.workspaces")),
                Map.of());
        String caller = name("accounts.audit.History");
        var statements = TableUses.inSource(
                Map.of(
                        caller,
                        List.of(
                                "SELECT id FROM organization WHERE id = :organization_id",
                                "DELETE FROM workspace WHERE id = :workspace_id")),
                schema);
        assertThat(sizes(TableUses.refused(statements, modules, schema)))
                .isEqualTo(Map.of(
                        "accounts",
                        Map.of("organizations organization reads", 1, "organizations workspace writes", 1)));
        assertThat(modules.refuses(new ServerParts.Use(caller, name("organizations.organization.Organization"))))
                .isTrue();
        assertThat(modules.refuses(new ServerParts.Use(caller, name("organizations.workspaces.Workspace"))))
                .isTrue();
    }

    @Test
    void shouldRefuseDirectAndIndirectReadsOfALowerModule() {
        var modules = MODULES;
        var reader = new ServerParts.Use(name("mentoring.A"), "account");
        assertThat(sizes(TableUses.refused(Map.of(TableUses.READS, List.of(reader)), modules, SCHEMA)))
                .isEqualTo(Map.of("mentoring", Map.of("accounts account reads", 1)));
        assertThat(sizes(TableUses.refused(
                        TableUses.inFunctions(
                                Map.of("board_feedback", Set.of("owner")),
                                Map.of("owner", "SELECT 1 FROM account", "status", "SELECT 2 FROM account"),
                                Map.of(name("mentoring.A"), List.of("SELECT status(?)")),
                                Map.of(),
                                modules,
                                SCHEMA),
                        modules,
                        SCHEMA)))
                .as("through a trigger and through a called function")
                .isEqualTo(Map.of("mentoring", Map.of("accounts account database-reads", 2)));
        assertThat(TableUses.refused(
                        Map.of(TableUses.KEY, List.of(new ServerParts.Use("board_feedback", "account"))),
                        modules,
                        SCHEMA))
                .as("a key in the order")
                .isEmpty();
        var other = new ServerParts.Use(name("mentoring.B"), "account");
        assertThat(TableUses.violations(
                        TableUses.refused(Map.of(TableUses.READS, List.of(reader, other)), modules, SCHEMA)))
                .containsExactly("mentoring.A -> accounts account reads", "mentoring.B -> accounts account reads");
    }

    @Test
    void shouldFindAUseAcrossTheBorderOfThePlatform() {
        var platform = new ServerParts.Use(name("platform.A"), "account");
        var module = new ServerParts.Use(name("mentoring.A"), "shedlock");
        var key = new ServerParts.Use("shedlock", "account");
        var own = List.of(
                new ServerParts.Use(name("platform.A"), "shedlock"), new ServerParts.Use("board_feedback", "account"));
        assertThat(TableUses.acrossPlatform(
                        Map.of(TableUses.READS, List.of(platform, module), TableUses.KEY, List.of(key)),
                        MODULES,
                        SCHEMA))
                .as("a module can read a table of the platform")
                .isEqualTo(Map.of(TableUses.READS, Set.of(platform), TableUses.KEY, Set.of(key)));
        assertThat(TableUses.acrossPlatform(
                        Map.of(TableUses.DATABASE_WRITES, List.of(module), TableUses.WRITES, own), MODULES, SCHEMA))
                .isEqualTo(Map.of(TableUses.DATABASE_WRITES, Set.of(module)));
    }

    @Test
    void shouldFindAUseOfAToolsTableOutsideTheTool() {
        var refused = Set.of(
                new ServerParts.Use(name("context.entities.items.item.ItemService"), "gitlab.issue"),
                new ServerParts.Use(name("context.integrations.github.entities.items.IssueSync"), "gitlab.issue"),
                new ServerParts.Use("item", "gitlab.issue"),
                new ServerParts.Use("github.issue", "gitlab.issue"));
        var uses = new HashSet<>(refused);
        uses.add(new ServerParts.Use(name("context.integrations.gitlab.entities.items.IssueSync"), "gitlab.issue"));
        uses.add(new ServerParts.Use("gitlab.note", "gitlab.issue"));
        uses.add(new ServerParts.Use("gitlab.issue", "account"));
        // The schema of a module is no tool. Its owner comes from TableOwners, as for a table of public.
        uses.add(new ServerParts.Use(name("mentoring.Mentor"), "reviews.dispute"));
        uses.add(new ServerParts.Use("board_feedback", "reviews.finding"));

        assertThat(TableUses.outsideItsTool(TableUses.READS, uses)).containsExactlyInAnyOrderElementsOf(refused);
    }

    @Test
    void shouldLetOnlyTheHostsJoinTheirWorkToGitAndNeverWriteItsTables() {
        var host = new ServerParts.Use(name("context.integrations.github.entities.items.PullRequests"), "git.commit");
        var other = new ServerParts.Use(name("context.integrations.slack.queries.Messages"), "git.commit");
        var queue = new ServerParts.Use(name("context.integrations.gitlab.sync.Job"), "git.account_question");
        var uses = Set.of(host, other, queue);
        assertThat(TableUses.outsideItsTool(TableUses.READS, uses)).containsExactlyInAnyOrder(other, queue);
        assertThat(TableUses.outsideItsTool(TableUses.WRITES, uses)).containsExactlyInAnyOrderElementsOf(uses);
        var wrong = new ServerParts.Use("github.commit", "git.actor");
        var unrelated = new ServerParts.Use("gitlab.issue", "git.commit");
        assertThat(TableUses.outsideItsTool(
                        TableUses.KEY,
                        Set.of(
                                wrong,
                                unrelated,
                                new ServerParts.Use("gitlab.merge_request_commit", "git.commit"),
                                new ServerParts.Use("github.repository", "git.repository"))))
                .containsExactlyInAnyOrder(wrong, unrelated);
    }

    @Test
    void shouldReadEachStoreOfAPersonAsAWrite() throws IOException {
        var statements =
                TableUses.statements(List.of(HephaestusArchitectureTest.classes.get(ModelSettingsDataCatalog.class)));
        assertThat(TableUses.inSource(statements, new Schema(Map.of("instance_llm_settings", name("ai")), Map.of()))
                        .get(TableUses.WRITES))
                .contains(new ServerParts.Use(ModelSettingsDataCatalog.class.getName(), "instance_llm_settings"));
    }

    @Test
    void shouldFindTheTablesOfATriggerAndOfACalledFunction() {
        var bodies = Map.of(
                "erase",
                "BEGIN PERFORM forget(OLD.id); PERFORM person_row_sweep(OLD.id); END",
                "forget",
                "DELETE FROM board_feedback; -- FROM answer",
                "answers",
                "SELECT count(*) FROM answer WHERE id = 1",
                TableUses.SHARED_ERASURE,
                "DELETE FROM learning_entry WHERE id = 1");
        assertThat(sizes(TableUses.refused(
                        TableUses.inFunctions(
                                Map.of("account", Set.of("erase")),
                                bodies,
                                Map.of(name("learning.A"), List.of("SELECT answers(?)")),
                                Map.of(),
                                MODULES,
                                SCHEMA),
                        MODULES,
                        SCHEMA)))
                .isEqualTo(Map.of(
                        "accounts", Map.of("mentoring board_feedback database-writes", 1),
                        "learning", Map.of("mentoring answer database-reads", 1)));
    }

    @Test
    void shouldFindAnUnusedFunctionAndATriggerThatCrossModules() {
        var bodies = Map.of(
                "unreachable", "UPDATE answer SET text = NULL FROM public.account",
                "cleanup", "DELETE FROM board_feedback",
                "same_module", "DELETE FROM board_feedback USING answer",
                "shared", "PERFORM cleanup()");
        assertThat(TableUses.acrossModules(
                        bodies,
                        Map.of("account", Set.of("cleanup"), "answer", Set.of("same_module", "shared")),
                        MODULES,
                        SCHEMA))
                .containsExactlyInAnyOrder("unreachable -> [accounts, mentoring]", "account -> cleanup -> [mentoring]");
    }

    @Test
    void shouldCheckEachPrivateErasureStepAtItsOwner() {
        var bodies = new HashMap<>(Map.of(
                TableUses.SHARED_ERASURE,
                "PERFORM public.erasure_mentoring_feedback(ids)",
                TableUses.ORGANIZATION_ERASURE,
                "PERFORM public.erasure_accounts_people(ids)",
                "erasure_mentoring_feedback",
                "DELETE FROM board_feedback",
                "erasure_accounts_people",
                "DELETE FROM account"));
        var contracts = Map.of("admitted", "accounts");
        var result = TableUses.erasure(bodies, contracts, MODULES, SCHEMA);
        assertThat(result.violations()).isEmpty();
        assertThat(result.organizationWrites()).containsExactly("account");
        assertThat(result.steps()).containsExactlyInAnyOrder("erasure_accounts_people", "erasure_mentoring_feedback");
        bodies.put("erasure_mentoring_feedback", "DELETE FROM board_feedback USING public.account");
        assertThat(TableUses.erasure(bodies, contracts, MODULES, SCHEMA).violations())
                .containsExactly("erasure_mentoring_feedback -> account");
        bodies.put("erasure_mentoring_feedback", "DELETE FROM public.account");
        assertThat(TableUses.erasure(bodies, contracts, MODULES, SCHEMA).violations())
                .containsExactly("erasure_mentoring_feedback -> account");
        bodies.put("erasure_mentoring_feedback", "DELETE FROM answer; PERFORM public.erasure_accounts_people(ids)");
        assertThat(TableUses.erasure(bodies, contracts, MODULES, SCHEMA).violations())
                .containsExactly("erasure_mentoring_feedback");
        bodies.put("erasure_mentoring_feedback", "DELETE FROM answer; EXECUTE command");
        bodies.put("another_caller", "PERFORM public.erasure_accounts_people(ids)");
        assertThat(TableUses.erasure(bodies, contracts, MODULES, SCHEMA).violations())
                .containsExactlyInAnyOrder("another_caller", "erasure_mentoring_feedback");
        bodies.remove("another_caller");
        bodies.put("erasure_mentoring_feedback", "DELETE FROM board_feedback");
        bodies.put("admitted", "SELECT FROM account");
        bodies.put("hidden", "SELECT FROM account");
        bodies.put(
                TableUses.SHARED_ERASURE,
                "PERFORM admitted(); PERFORM hidden(); PERFORM public.erasure_mentoring_feedback(ids)");
        assertThat(TableUses.erasure(bodies, contracts, MODULES, SCHEMA).violations())
                .as("A published function has its own check. Another function that reads a table is refused")
                .containsExactly("hidden");
    }

    @Test
    void shouldCallAContractOfALowerModuleOnlyFromAbove() {
        var bodies = Map.of(
                "raise",
                "UPDATE account SET x = 1",
                "deliver",
                "UPDATE board_feedback SET x = 1",
                "changed",
                "BEGIN PERFORM raise(OLD.id); UPDATE account SET x = 2; END",
                "ended",
                "BEGIN PERFORM raise(OLD.id); END",
                "left",
                "BEGIN PERFORM deliver(OLD.id); END");
        var contracts = Map.of("raise", "accounts", "deliver", "mentoring");
        assertThat(sizes(TableUses.refused(
                        TableUses.inFunctions(
                                Map.of(
                                        "board_feedback",
                                        Set.of("ended"),
                                        "answer",
                                        Set.of("changed"),
                                        "account",
                                        Set.of("left")),
                                bodies,
                                Map.of(
                                        name("mentoring.A"), List.of("SELECT raise(?)"),
                                        name("learning.A"), List.of("SELECT deliver(?)")),
                                contracts,
                                MODULES,
                                SCHEMA),
                        MODULES,
                        SCHEMA)))
                .as("a call from below, from a trigger and from a class, and what the caller writes beside the call")
                .isEqualTo(Map.of(
                        "accounts", Map.of("mentoring board_feedback database-writes", 1),
                        "learning", Map.of("mentoring board_feedback database-writes", 1),
                        "mentoring", Map.of("accounts account database-writes", 1)));
    }

    @Test
    void shouldFindAContractThatHidesMoreThanItsOwnTables() {
        var bodies = Map.of(
                "raise", "UPDATE account SET x = 1",
                "both", "UPDATE account SET x = (SELECT 1 FROM board_feedback)",
                "through", "BEGIN PERFORM raise(1); UPDATE account SET x = 1; END");
        assertThat(TableUses.wrongContracts(
                        Map.of("raise", "accounts", "both", "accounts", "through", "accounts", "gone", "accounts"),
                        bodies,
                        MODULES,
                        SCHEMA))
                .containsExactly("both", "gone", "through");
        assertThat(TableUses.wrongContracts(Map.of("raise", "mentoring"), bodies, MODULES, SCHEMA))
                .as("a wrong owner")
                .containsExactly("raise");
    }

    @Test
    void shouldAcceptAContractThatCallsASettingReader() {
        assertThat(contractsWithHelper("SELECT nullif(current_setting('tenant', true), '')::bigint"))
                .isEmpty();
    }

    @Test
    void shouldRefuseAContractWhoseHelperReadsATable() {
        assertThat(contractsWithHelper("SELECT id FROM public.account")).containsExactly("owner");
        assertThat(contractsWithHelper("TABLE public.board_feedback")).containsExactly("owner");
    }

    @Test
    void shouldRefuseAContractWhoseHelperCallsAnotherFunction() {
        assertThat(contractsWithHelper("SELECT public.OTHER()")).containsExactly("owner");
        assertThat(contractsWithHelper("SELECT public.\"other\"()")).containsExactly("owner");
    }

    @Test
    void shouldRefuseAContractWhoseHelperRunsDynamicSql() {
        assertThat(contractsWithHelper("BEGIN EXECUTE 'SELECT id FROM account'; END"))
                .containsExactly("owner");
    }

    private static Set<String> contractsWithHelper(String helper) {
        var bodies = Map.of(
                "owner", "SELECT id FROM account WHERE organization_id = public.bound_organization()",
                "bound_organization", helper,
                "other", "SELECT 1");
        return TableUses.wrongContracts(Map.of("owner", "accounts"), bodies, MODULES, SCHEMA);
    }

    @Test
    void shouldAcceptOnlyDeclaredPlatformTablesInAPlatformContract() {
        var schema = new Schema(Map.of("audit", name("platform.audit"), "other", name("unknown")), Map.of());
        var bodies = Map.of(
                "record_event", "INSERT INTO audit VALUES (1)",
                "copy_event", "INSERT INTO audit SELECT * FROM other");
        assertThat(TableUses.wrongContracts(
                        Map.of("record_event", "platform", "copy_event", "platform"), bodies, MODULES, schema))
                .containsExactly("copy_event");
    }

    @Test
    void shouldRefuseAForeignKeyOnlyAgainstTheOrder() {
        assertThat(sizes(TableUses.refused(
                        Map.of(
                                TableUses.KEY,
                                List.of(
                                        new ServerParts.Use("account", "board_feedback"),
                                        new ServerParts.Use("board_feedback", "account"),
                                        new ServerParts.Use("board_feedback", "learning_entry"))),
                        MODULES,
                        SCHEMA)))
                .isEqualTo(Map.of("accounts", Map.of("mentoring board_feedback key", 1)));
    }

    private static final String TABLE = "after_constant";

    @SuppressWarnings({"unused", "UnusedNestedClass", "UnusedMethod"}) // Read by ArchUnit only.
    private interface ConstantQueries extends Repository<Object, Long> {
        @Query(
                value = "SELECT * FROM /* rows */ " + TABLE,
                countQuery = "SELECT count(*) FROM \"public\".\"in_count\" x",
                nativeQuery = true)
        List<Long> page();

        @Query(
                value = "SELECT '--' AS separator, r.* FROM after_dashes r WHERE r.note <> 'FROM in_literal'",
                nativeQuery = true)
        List<Long> separated();

        @Query(value = "SELECT $$--$$ AS separator, r.* FROM public . after_dollar_quote r", nativeQuery = true)
        List<Long> dollarQuoted();

        @Query(value = "SELECT 1 AS \"revision$tag$\" FROM after_identifier", nativeQuery = true)
        List<Long> dollarInAnIdentifier();
    }

    @SuppressWarnings({"unused", "UnusedNestedClass", "UnusedMethod"}) // Read by ArchUnit only.
    private interface EntityQueries extends Repository<Object, Long> {
        @Query(
                "SELECT f FROM BoardFeedback f, Review r JOIN Result s ON s.id = f.resultId JOIN f.review v WHERE v.id = r.id")
        List<Object> joined();

        @Query(
                "UPDATE BoardFeedback f SET f.state = 'READY' WHERE EXISTS (SELECT 1 FROM Result r WHERE r.id = f.resultId)")
        void change();

        @Query(
                value = "SELECT f FROM BoardFeedback f JOIN FETCH f.review",
                countQuery = "SELECT count(r) FROM Review r JOIN Result s ON s.review = r JOIN Review o ON o.id = s.id")
        List<Object> page();
    }

    private static List<String> annotationSql(Class<?> queries) {
        return HephaestusArchitectureTest.classesWithTests.get(queries).getMethods().stream()
                .flatMap(method -> SourceSql.annotationSql(method, false).stream())
                .toList();
    }

    /** Each table that the statements name. The name of a fixture table says where it stands. */
    private static Set<Named> named(List<String> statements) {
        var known = Set.of(
                "in_annotation",
                "in_comment",
                "in_sql_comment",
                "in_literal",
                "in_count",
                "after_literal",
                "after_join",
                "after_comment",
                "after_constant",
                "after_dashes",
                "after_dollar_quote",
                "after_identifier",
                "first",
                "second");
        return statements.stream()
                .flatMap(sql -> TableUses.tables(sql, known).stream())
                .collect(Collectors.toSet());
    }

    private static String name(String fixture) {
        return BASE_PACKAGE + "." + fixture;
    }

    private static Set<Named> tables(String sql) {
        return TableUses.tables(sql, SCHEMA.tables().keySet());
    }

    private static Named read(String table) {
        return new Named(table, false);
    }

    private static Named written(String table) {
        return new Named(table, true);
    }

    private static Map<String, Map<String, Integer>> source(String type, String... sql) {
        var statements = Map.of(name(type), List.of(sql));
        return sizes(TableUses.refused(TableUses.inSource(statements, SCHEMA), MODULES, SCHEMA));
    }

    private static Map<String, Map<String, Integer>> sizes(Map<String, Map<String, Set<ServerParts.Use>>> refused) {
        var sizes = new HashMap<String, Map<String, Integer>>();
        refused.forEach((module, lines) -> sizes.put(
                module,
                lines.entrySet().stream()
                        .collect(Collectors.toMap(
                                Map.Entry::getKey, line -> line.getValue().size()))));
        return sizes;
    }
}
