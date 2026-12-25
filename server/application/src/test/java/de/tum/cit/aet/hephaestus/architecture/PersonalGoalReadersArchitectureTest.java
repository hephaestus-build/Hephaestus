package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ErasableExportSources;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportBundle;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.mentor.checkin.CheckIns;
import de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoalController;
import de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoals;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Only the owner's route, the owner's export and a private answer to the owner in the app read a personal goal (#4924,
 * #7583). The mentor's answer sources and the check-ins learn only which goal the owner keeps, by its id. No other
 * conversation, agent, review or Slack code may reach the words: not through the service or the export port, not by calling the controller, not through the entity with an {@code EntityManager}, not through a second mapping of the table, and not with SQL or JPQL.
 */
class PersonalGoalReadersArchitectureTest extends HephaestusArchitectureTest {
    private static final String MEMORY = "de.tum.cit.aet.hephaestus.mentor.memory.";
    private static final String ANSWER_SOURCES = "de.tum.cit.aet.hephaestus.mentor.adapter.MentorAnswerSources";
    private static final String HOST = "de.tum.cit.aet.hephaestus.mentor.conversation.host.";
    /** The one reader of the words outside the owner's route and export. */
    private static final String TURN_GOAL = HOST + "TurnGoal";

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
                .doNotHaveFullyQualifiedName(MEMORY + "PersonalGoalExportAdapter")
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(AccountPersonalGoalExport.class.getName())
                .because("the export reads the goal only for its owner, under the export source fence")
                .check(classes);
        // The service makes the exported goal, and the bundle carries it into the owner's file.
        noClasses()
                .that()
                .doNotBelongToAnyOf(AccountPersonalGoalExport.class, ErasableExportSources.class, PersonalGoals.class)
                .and()
                .doNotHaveFullyQualifiedName(ExportBundle.class.getName())
                .and()
                .doNotHaveFullyQualifiedName(ExportBundle.class.getName() + "$ErasableSources")
                .and()
                .doNotHaveFullyQualifiedName(MEMORY + "PersonalGoalExportAdapter")
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(AccountPersonalGoalExport.Goal.class.getName())
                .because("only the owner's export carries the words of the goal in this form")
                .check(classes);
    }

    /**
     * The owner's route, export, erasure and recovery, a turn in the app, the mentor's answer sources and the check-ins.
     * The turn reads the words of the goal that the person saved for its workspace. The answer sources
     * and the check-ins read only which goal the person keeps, as its id and never its words, under owner row-level
     * security, as the owner route does.
     */
    @Test
    void shouldLetOnlyTheOwnersPathsTheAppTurnTheAnswerSourcesAndTheCheckInsUseTheService() {
        noClasses()
                .that()
                .doNotBelongToAnyOf(PersonalGoalController.class, CheckIns.class)
                .and()
                .doNotHaveFullyQualifiedName(MEMORY + "PersonalGoalExportAdapter")
                .and()
                .doNotHaveFullyQualifiedName(MEMORY + "PersonalGoalErasureAdapter")
                .and()
                .doNotHaveFullyQualifiedName(MEMORY + "PersonalGoalRecoveryAdapter")
                .and()
                .doNotHaveFullyQualifiedName(ANSWER_SOURCES)
                .and()
                .doNotHaveFullyQualifiedName(TURN_GOAL)
                .should()
                .dependOnClassesThat()
                .belongToAnyOf(PersonalGoals.class)
                .because("a personal goal is read only by its owner's route and export and for a private answer to the"
                        + " owner, and the answer sources and the check-ins ask which goal the owner keeps")
                .check(classes);
    }

    /** The answer sources and the check-ins must not reach the words through the service. */
    @Test
    void shouldGiveOtherPackagesOnlyTheIdOfTheKeptGoal() {
        var ids = Set.of("keptGoalId", "lockKeptGoalId");
        assertThat(classes.stream()
                        .filter(type -> !type.getName().startsWith(MEMORY))
                        .flatMap(type -> type.getAccessesFromSelf().stream())
                        .filter(access -> access.getTargetOwner().isEquivalentTo(PersonalGoals.class))
                        .filter(access -> !ids.contains(access.getName())
                                && !(access.getOriginOwner().getName().equals(TURN_GOAL)
                                        && access.getName().equals("goalForAnswer")))
                        .map(JavaAccess::getDescription))
                .isEmpty();
        assertThat(classes.get(PersonalGoals.class).getMethods().stream()
                        .filter(method -> ids.contains(method.getName())))
                .hasSize(2)
                .allSatisfy(method -> assertThat(method.getRawReturnType().isEquivalentTo(UUID.class))
                        .isTrue());
    }

    /** The words leave {@code TurnGoal} only into the situation of the same turn, which is never stored. */
    @Test
    void shouldGiveTheGoalForAnAnswerOnlyToTheAppTurnsSituation() {
        noClasses()
                .that()
                .haveNameNotMatching(Pattern.quote(MEMORY) + "(?:GoalForAnswer|PersonalGoals)")
                .and()
                .haveNameNotMatching(
                        Pattern.quote(HOST) + "(?:TurnGoal|TurnSituation|ConversationTurnContexts(?:\\$Prepared)?)")
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(MEMORY + "GoalForAnswer")
                .because("no review, digest, team answer or Slack turn may contain the goal")
                .check(classes);
        // A caller of TurnGoal that only passes the result on depends on no GoalForAnswer.
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(HOST + "TurnSituation")
                .and()
                .doNotHaveFullyQualifiedName(TURN_GOAL)
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(TURN_GOAL)
                .because(
                        "TurnGoal does not check the surface of the turn: ConversationTurnContexts asks for a goal only in the app")
                .check(classes);
        assertThat(classes.stream()
                        .flatMap(type -> type.getAccessesFromSelf().stream())
                        .filter(access -> access.getTargetOwner().getName().equals(HOST + "TurnSituation")
                                && access.getName().equals("goal"))
                        .map(access -> access.getOriginOwner().getName())
                        .filter(origin -> !origin.equals(HOST + "TurnSituation"))
                        .distinct())
                .containsExactly(HOST + "ConversationTurnContexts");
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
                .haveNameNotMatching(Pattern.quote(MEMORY)
                        + "(?:PersonalGoal|PersonalGoals|PersonalGoalRepository|PersonalGoalDTO)(?:\\$.*)?")
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(MEMORY + "PersonalGoal")
                .because("PersonalGoals binds the owner and holds the write fence before each read and write")
                .check(classes);
        noClasses()
                .that()
                .doNotBelongToAnyOf(PersonalGoals.class)
                .should()
                .dependOnClassesThat()
                .haveFullyQualifiedName(MEMORY + "PersonalGoalRepository")
                .because("PersonalGoals binds the owner and holds the write fence before each read and write")
                .check(classes);
    }

    /**
     * Native SQL, JPQL and a table mapping name the goal in a string, outside the class graph. Only these files may:
     * the entity maps the table, the erasure adapter declares the column that it erases, the repository deletes the row,
     * and the tenancy list names the table. None of them returns the words to another package.
     */
    @Test
    void shouldNameTheGoalInAStringOnlyWhereItsRowIsMappedOrErased() throws IOException {
        try (Stream<Path> files = Files.walk(PRODUCTION_SOURCES)) {
            var naming = files.filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> namesTheGoal(read(path)))
                    .map(path -> PRODUCTION_SOURCES.relativize(path).toString().replace('\\', '/'))
                    .toList();
            assertThat(naming)
                    .containsExactlyInAnyOrder(
                            MEMORY.replace('.', '/') + "PersonalGoal.java",
                            MEMORY.replace('.', '/') + "PersonalGoalErasureAdapter.java",
                            MEMORY.replace('.', '/') + "PersonalGoalRepository.java",
                            "de/tum/cit/aet/hephaestus/platform/tenancy/WorkspaceScopedTables.java");
        }
    }

    /** Each form that a keyword-before-name rule missed (#5745 review). */
    @Test
    void shouldFindTheGoalInEveryFormOfQuery() {
        assertThat(Stream.of(
                        "\"SELECT g.words FROM (VALUES (1)) v(x), personal_goal g WHERE g.account_id = :id\"",
                        "\"SELECT g.words FROM Account a, PersonalGoal g WHERE g.accountId = a.id\"",
                        "\"SELECT g.words FROM de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoal g\"",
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
                .containsExactly(MEMORY + "PersonalGoal");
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
