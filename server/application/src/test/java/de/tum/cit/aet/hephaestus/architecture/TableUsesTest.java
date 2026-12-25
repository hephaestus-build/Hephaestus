package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.adapter.AgentPersonDataCatalog;
import de.tum.cit.aet.hephaestus.architecture.TableUses.Named;
import de.tum.cit.aet.hephaestus.architecture.TableUses.Schema;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("architecture")
class TableUsesTest {
    private static final TargetModules MODULES = TargetModules.parse(List.of(
            "Accounts\topen",
            "Practices\tclosed",
            "Mentor\topen",
            "accounts\tAccounts",
            "practices\tPractices",
            "mentor\tMentor"));

    private static final Schema SCHEMA = new Schema(
            Map.of(
                    "account", name("accounts.Account"),
                    "practice", name("practices"),
                    "feedback", name("mentor.Feedback"),
                    "answer", name("mentor.Answer"),
                    "shedlock", name("platform")),
            Map.of("Account", "account", "Feedback", "feedback"));

    @Test
    void shouldTellAReadFromAWrite() {
        assertThat(tables("INSERT INTO account (id) SELECT id FROM practice p, feedback f"))
                .containsExactlyInAnyOrder(written("account"), read("practice"), read("feedback"));
        assertThat(tables("DELETE FROM \"public\".\"account\" USING practice"))
                .containsExactlyInAnyOrder(written("account"), read("practice"));
        assertThat(Stream.of(
                                "UPDATE ONLY account SET x = 1",
                                "MERGE INTO account a",
                                "BEGIN TRUNCATE TABLE account; END")
                        .flatMap(sql -> tables(sql).stream()))
                .hasSize(3)
                .containsOnly(written("account"));
        assertThat(Stream.of(
                                "DELETE Feedback f WHERE f.id = 1",
                                "INSERT Feedback (id) VALUES (1)",
                                "UPDATE VERSIONED Feedback f")
                        .flatMap(jpql -> TableUses.entities(jpql, SCHEMA.entities()).stream()))
                .as("HQL needs no FROM and no INTO")
                .hasSize(3)
                .containsOnly(written("feedback"));
        assertThat(tables("LOCK TABLE account IN SHARE MODE")).containsExactly(read("account"));
        assertThat(tables("SELECT 1 WHERE a IS DISTINCT FROM account FOR UPDATE feedback"))
                .isEmpty();
    }

    @Test
    void shouldRefuseAWriteInBothDirectionsAndAReadAgainstTheOrder() {
        assertThat(source("mentor.A", "UPDATE account SET x = 1", "SELECT a FROM Account a"))
                .as("a read in the order is free while the module is open")
                .isEqualTo(Map.of("Mentor", Map.of("Accounts account writes", 1)));
        assertThat(source("accounts.A", "DELETE FROM feedback WHERE id = 1", "SELECT f FROM Feedback f"))
                .isEqualTo(Map.of("Accounts", Map.of("Mentor feedback writes", 1, "Mentor feedback reads", 1)));
        assertThat(source("mentor.A", "SELECT * FROM practice"))
                .as("a closed module")
                .isEqualTo(Map.of("Mentor", Map.of("Practices practice reads", 1)));
        assertThat(source("mentor.A", "SELECT * FROM feedback, shedlock")).isEmpty();
    }

    @Test
    void shouldReadEachStoreOfAPersonAsAWrite() throws IOException {
        var statements =
                TableUses.statements(List.of(HephaestusArchitectureTest.classes.get(AgentPersonDataCatalog.class)));
        assertThat(TableUses.inSource(statements, new Schema(Map.of("review_job", name("reviews")), Map.of()))
                        .get(TableUses.WRITES))
                .contains(new Borders.Use(AgentPersonDataCatalog.class.getName(), "review_job"));
    }

    @Test
    void shouldFindTheTablesOfATriggerAndOfACalledFunction() {
        var bodies = Map.of(
                "erase",
                "BEGIN PERFORM forget(OLD.id); PERFORM person_row_sweep(OLD.id); END",
                "forget",
                "DELETE FROM feedback; -- FROM answer",
                "answers",
                "SELECT count(*) FROM answer WHERE id = 1",
                TableUses.SHARED_ERASURE,
                "DELETE FROM practice WHERE id = 1");
        assertThat(sizes(TableUses.refused(
                        TableUses.inFunctions(
                                Map.of("account", Set.of("erase")),
                                bodies,
                                Map.of(name("practices.A"), List.of("SELECT answers(?)")),
                                SCHEMA),
                        MODULES,
                        SCHEMA)))
                .isEqualTo(Map.of(
                        "Accounts", Map.of("Mentor feedback database-writes", 1),
                        "Practices", Map.of("Mentor answer database-reads", 1)));
    }

    @Test
    void shouldRefuseAForeignKeyOnlyAgainstTheOrder() {
        assertThat(sizes(TableUses.refused(
                        Map.of(
                                TableUses.KEY,
                                List.of(
                                        new Borders.Use("account", "feedback"),
                                        new Borders.Use("feedback", "account"),
                                        new Borders.Use("feedback", "practice"))),
                        MODULES,
                        SCHEMA)))
                .isEqualTo(Map.of("Accounts", Map.of("Mentor feedback key", 1)));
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

    private static Map<String, Map<String, Integer>> sizes(Map<String, Map<String, Set<Borders.Use>>> refused) {
        var sizes = new HashMap<String, Map<String, Integer>>();
        refused.forEach((module, lines) -> sizes.put(
                module,
                lines.entrySet().stream()
                        .collect(Collectors.toMap(
                                Map.Entry::getKey, line -> line.getValue().size()))));
        return sizes;
    }
}
