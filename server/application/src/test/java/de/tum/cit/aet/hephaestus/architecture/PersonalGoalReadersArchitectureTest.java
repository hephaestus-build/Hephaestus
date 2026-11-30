package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.account.PersonalGoalController;
import de.tum.cit.aet.hephaestus.account.PersonalGoals;
import de.tum.cit.aet.hephaestus.core.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountPersonalGoalExport;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Only the owner's route and the owner's export read a personal goal (#4924). No mentor, conversation, agent or Slack
 * module may reach the words: not through the service or the export port, not by calling the controller, not through
 * the entity with an {@code EntityManager}, and not with SQL.
 */
class PersonalGoalReadersArchitectureTest extends HephaestusArchitectureTest {
    private static final String ACCOUNT = "de.tum.cit.aet.hephaestus.account.";
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");

    /** A query that reads or changes the table, in SQL or in JPQL by the entity's name. */
    private static final Pattern PERSONAL_GOAL_QUERY = Pattern.compile(
            "\\b(?:from|join|into|update|delete from|truncate(?: table)?) (?:only )?"
                    + "(?:\"?public\"?\\s*\\.\\s*)?\"?(?:personal_goal|PersonalGoal)\"?(?![\\w$])",
            Pattern.CASE_INSENSITIVE);

    @Test
    void shouldLetOnlyTheExportWorkerUseTheGoalExportPort() {
        noClasses()
                .that()
                .doNotBelongToAnyOf(ExportGenerationWorker.class)
                .and()
                .doNotHaveFullyQualifiedName(ACCOUNT + "adapter.PersonalGoalExportAdapter")
                .should()
                .dependOnClassesThat()
                .belongToAnyOf(AccountPersonalGoalExport.class)
                .because("the export reads the goal only for its owner, under the export source fence")
                .check(classes);
    }

    @Test
    void shouldLetOnlyTheOwnerRouteAndTheExportAdapterUseTheService() {
        noClasses()
                .that()
                .doNotBelongToAnyOf(PersonalGoalController.class)
                .and()
                .doNotHaveFullyQualifiedName(ACCOUNT + "adapter.PersonalGoalExportAdapter")
                .should()
                .dependOnClassesThat()
                .belongToAnyOf(PersonalGoals.class)
                .because("a personal goal is read and changed only by its owner's route and the owner's export")
                .check(classes);
    }

    /** Spring calls the route for the signed-in owner. A bean that called {@code read()} would skip that binding. */
    @Test
    void shouldLetNoClassCallTheOwnerRoute() {
        noClasses()
                .that()
                .doNotBelongToAnyOf(PersonalGoalController.class)
                .should()
                .dependOnClassesThat()
                .belongToAnyOf(PersonalGoalController.class)
                .because("only the owner's request reaches the goal route")
                .check(classes);
    }

    /** {@code EntityManager.find(PersonalGoal.class, …)} and a criteria query both depend on the entity. */
    @Test
    void shouldKeepTheGoalEntityInsideTheService() {
        noClasses()
                .that()
                .haveNameNotMatching(Pattern.quote(ACCOUNT)
                        + "(?:PersonalGoal|PersonalGoals|PersonalGoalRepository|PersonalGoalDTO)(?:\\$.*)?")
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(ACCOUNT + "PersonalGoal")
                .because("PersonalGoals binds the owner and holds the write fence before each read and write")
                .check(classes);
        noClasses()
                .that()
                .doNotBelongToAnyOf(PersonalGoals.class)
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(ACCOUNT + "PersonalGoalRepository")
                .because("PersonalGoals binds the owner and holds the write fence before each read and write")
                .check(classes);
    }

    /**
     * Native SQL and JPQL strings name the table outside the class graph. Erasure deletes the row, and recovery
     * replays a Forget; neither returns the words.
     */
    @Test
    void shouldNameTheGoalTableInSqlOnlyInErasureAndRecovery() throws IOException {
        try (Stream<Path> files = Files.walk(PRODUCTION_SOURCES)) {
            var querying = files.filter(path -> path.toString().endsWith(".java"))
                    .filter(PersonalGoalReadersArchitectureTest::queriesTheGoal)
                    .map(path -> PRODUCTION_SOURCES.relativize(path).toString().replace('\\', '/'))
                    .toList();
            assertThat(querying)
                    .containsExactlyInAnyOrder(
                            ACCOUNT.replace('.', '/') + "adapter/PersonalGoalErasureAdapter.java",
                            ACCOUNT.replace('.', '/') + "adapter/PersonalGoalRecoveryAdapter.java");
        }
    }

    private static boolean queriesTheGoal(Path file) {
        try {
            return SourceSql.statements(Files.readString(file)).stream()
                    .anyMatch(sql -> PERSONAL_GOAL_QUERY.matcher(sql).find());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
