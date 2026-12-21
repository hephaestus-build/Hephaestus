package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.PersonalGoalController;
import de.tum.cit.aet.hephaestus.accounts.PersonalGoals;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ErasableExportSources;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.accounts.spi.KeptGoals;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Only the owner's route and the owner's export read a personal goal (#4924). The mentor's answer sources learn only
 * whether the owner still keeps a goal, by its id. No mentor, conversation, agent or Slack module may reach the words: not through the service or the export port, not by calling the controller, not through
 * the entity with an {@code EntityManager}, not through a second mapping of the table, and not with SQL or JPQL.
 */
class PersonalGoalReadersArchitectureTest extends HephaestusArchitectureTest {
    private static final String ACCOUNT = "de.tum.cit.aet.hephaestus.accounts.";
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java");

    /**
     * The table or the entity by name, in any form: {@code personal_goal}, {@code PersonalGoal}, quoted, qualified,
     * or listed after a comma or a subquery. A Java identifier is not a literal, so the classes that use the type do
     * not count.
     */
    private static final Pattern NAMES_THE_GOAL = Pattern.compile("\\bpersonal_?goal\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern TEXT_BLOCK = Pattern.compile("\"\"\"(.*?)\"\"\"", Pattern.DOTALL);
    // An unrolled loop, as in SourceSql: a repeated alternation recurses once per character and overflows on a long
    // literal.
    private static final Pattern STRING = Pattern.compile("\"([^\"\\\\\\n]*+(?:\\\\.[^\"\\\\\\n]*+)*+)\"");
    private static final Pattern JOINED = Pattern.compile("\"\\s*\\+\\s*\"");
    /** A character literal such as {@code '"'} would pair its quote with a string on the same line. */
    private static final Pattern CHARACTER = Pattern.compile("'(?:[^'\\\\\\n]|\\\\.)'");

    @Test
    void shouldLetOnlyTheExportWorkerUseTheGoalExportPort() {
        noClasses()
                .that()
                .doNotBelongToAnyOf(ExportGenerationWorker.class, ErasableExportSources.class)
                .and()
                .doNotHaveFullyQualifiedName(ACCOUNT + "adapter.PersonalGoalExportAdapter")
                .should()
                .dependOnClassesThat()
                .belongToAnyOf(AccountPersonalGoalExport.class)
                .because("the export reads the goal only for its owner, under the export source fence")
                .check(classes);
    }

    /**
     * The owner's route, the owner's export, and the port that the mentor reads through. All of them read under owner
     * row-level security. {@link #shouldReadTheGoalsWordsOnlyForAPersonsOwnQuestion} limits who gets the words.
     */
    @Test
    void shouldLetOnlyTheOwnerRouteTheExportAdapterAndTheAnswerSourcesUseTheService() {
        noClasses()
                .that()
                .doNotBelongToAnyOf(PersonalGoalController.class)
                .and()
                .doNotHaveFullyQualifiedName(ACCOUNT + "adapter.PersonalGoalExportAdapter")
                .and()
                .doNotHaveFullyQualifiedName(ACCOUNT + "adapter.KeptGoalsAdapter")
                .should()
                .dependOnClassesThat()
                .belongToAnyOf(PersonalGoals.class)
                .because("a personal goal is read only by its owner's route and export, and by an answer source"
                        + " that checks whether the owner still keeps it")
                .check(classes);
    }

    /**
     * An answer's sources need only the goal's id. The words go to one reader: the commitments of a question that the
     * person asked outside a workspace, after they confirmed that use.
     */
    @Test
    void shouldReadTheGoalsWordsOnlyForAPersonsOwnQuestion() {
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethodCallsFromSelf().stream())
                        .filter(call -> call.getTargetOwner().isAssignableTo(KeptGoals.class)
                                && call.getName().equals("current"))
                        .map(call -> call.getOriginOwner().getName())
                        .distinct())
                .containsExactly("de.tum.cit.aet.hephaestus.mentor.adapter.PersonalGoalCommitments");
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
     * Native SQL, JPQL and a table mapping name the goal in a string, outside the class graph. Only these files may:
     * the entity maps the table, erasure deletes the row, recovery replays a Forget, and the tenancy list names the
     * table. None of them returns the words to another module.
     */
    @Test
    void shouldNameTheGoalInAStringOnlyWhereItsRowIsMappedErasedOrRecovered() throws IOException {
        try (Stream<Path> files = Files.walk(PRODUCTION_SOURCES)) {
            var naming = files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> namesTheGoal(read(path)))
                    .map(path -> PRODUCTION_SOURCES.relativize(path).toString().replace('\\', '/'))
                    .toList();
            assertThat(naming)
                    .containsExactlyInAnyOrder(
                            ACCOUNT.replace('.', '/') + "PersonalGoal.java",
                            ACCOUNT.replace('.', '/') + "adapter/PersonalGoalErasureAdapter.java",
                            ACCOUNT.replace('.', '/') + "adapter/PersonalGoalRecoveryAdapter.java",
                            "de/tum/cit/aet/hephaestus/platform/tenancy/WorkspaceScopedTables.java");
        }
    }

    /** Each form that a keyword-before-name rule missed (#5745 review). */
    @Test
    void shouldFindTheGoalInEveryFormOfQuery() {
        assertThat(Stream.of(
                        "\"SELECT g.words FROM (VALUES (1)) v(x), personal_goal g WHERE g.account_id = :id\"",
                        "\"SELECT g.words FROM Account a, PersonalGoal g WHERE g.accountId = a.id\"",
                        "\"SELECT g.words FROM de.tum.cit.aet.hephaestus.accounts.PersonalGoal g\"",
                        "\"DELETE FROM x USING \\\"personal_goal\\\" g\"",
                        "\"TABLE public.personal_goal\"",
                        "\"SELECT words FROM \" + \"personal_\" + \"goal\"",
                        "@Table(name = \"personal_goal\") class GoalWords {}",
                        "\"\"\"\n    SELECT words\n    FROM personalgoal\n    \"\"\""))
                .allMatch(PersonalGoalReadersArchitectureTest::namesTheGoal);
        assertThat(namesTheGoal(
                        "@Operation(operationId = \"getPersonalGoal\") PersonalGoalDTO read(PersonalGoal goal)"))
                .isFalse();
    }

    /**
     * An entity without {@code @Table} maps the table named after its class, so a second {@code PersonalGoal} would
     * map it too.
     */
    @Test
    void shouldMapTheGoalTableWithOneEntity() {
        assertThat(classes.stream()
                        .filter(type -> type.isAnnotatedWith(Entity.class))
                        .filter(type -> type.getSimpleName().equalsIgnoreCase("PersonalGoal")
                                || (type.isAnnotatedWith(Table.class)
                                        && NAMES_THE_GOAL
                                                .matcher(type.getAnnotationOfType(Table.class)
                                                        .name())
                                                .matches()))
                        .map(JavaClass::getName))
                .containsExactly(ACCOUNT + "PersonalGoal");
    }

    private static boolean namesTheGoal(String javaSource) {
        String source =
                JOINED.matcher(CHARACTER.matcher(javaSource).replaceAll("")).replaceAll("");
        var blocks = TEXT_BLOCK.matcher(source);
        var literals = new StringBuilder();
        while (blocks.find()) literals.append(blocks.group(1)).append('\n');
        var strings = STRING.matcher(TEXT_BLOCK.matcher(source).replaceAll(""));
        while (strings.find()) literals.append(strings.group(1)).append('\n');
        return NAMES_THE_GOAL.matcher(literals).find();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
