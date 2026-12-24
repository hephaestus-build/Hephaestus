package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaField;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import jakarta.persistence.Entity;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

/**
 * Each query that reads practices names their state, or says that it includes drafts (ADR 0118 decision 7). In
 * {@code PracticeRepository} the name of the method says that it includes drafts. For native statements this test names
 * each exception and its reason.
 */
class DraftPracticeFilterArchTest extends HephaestusArchitectureTest {

    private static final Path SOURCES = Path.of("src/main/java/de/tum/cit/aet/hephaestus");
    /** The table name in lowercase, so neither JPQL ({@code FROM Practice p}) nor prose matches; the alias, if any. */
    private static final Pattern READS_PRACTICE = Pattern.compile(
            "\\b(?i:FROM|JOIN)\\s+practice\\b(?!_)(?:\\s+(?!(?i:WHERE|ON|JOIN|LEFT|ORDER|GROUP)\\b)(\\w+))?");

    /**
     * JPQL that reads the entity, by its name or through an association, and the class literal that a Criteria query or
     * the entity manager needs.
     */
    private static final Pattern READS_ENTITY = Pattern.compile(
            "\\b(?i:FROM|JOIN)\\s+(?i:FETCH\\s+)?(?:(?:\\w+\\.)*Practice|(?:\\w+\\.)+practice)\\b(?!\\.)|\\bPractice\\.class\\b");

    private static final Set<String> INHERITED_WRITES = Set.of("save", "delete", "flush");

    /** Each inherited read that production code may use, as {@code method reads name}, and why a draft may be in it. */
    private static final Map<String, String> INHERITED_READS = Map.of();

    private static final Pattern COMMENT_LINE = Pattern.compile("(?m)^\\s*(?:/?\\*|//).*$");

    private static final Pattern CONCATENATION = Pattern.compile("\"\\s*\\+\\s*\"");
    private static final String THROUGH_RESULTS =
            "reads practices through results, and a draft has none: a trial records no result";

    private static final Map<String, String> EXEMPT = Map.ofEntries(
            Map.entry("FeedbackRepository.java", THROUGH_RESULTS),
            Map.entry("FeedbackQueryRepository.java", THROUGH_RESULTS),
            Map.entry("DeliveredWorkFeedbackRepository.java", THROUGH_RESULTS),
            Map.entry("ResearchPracticeRepository.java", THROUGH_RESULTS),
            Map.entry(
                    "ReviewPracticeFilterRepository.java",
                    "resolves filters for recorded assignments, including trials whose requester Reviews checks"),
            Map.entry("PracticePurgeRepository.java", "deletes every practice of a purged workspace, drafts too"),
            Map.entry(
                    "UsageReleaseRepository.java",
                    "counts the review items of reviews that are not trials, and only a trial reviews a draft"));

    @Test
    void shouldNameThePracticeStateInEveryNativeReadOfPractices() throws IOException {
        var unnamed = new TreeSet<String>();
        var exemptSeen = new TreeMap<String, Boolean>();
        try (var files = Files.walk(SOURCES)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String name = file.getFileName().toString();
                for (String raw : Files.readString(file).split(";", -1)) {
                    String statement = CONCATENATION.matcher(raw).replaceAll("");
                    var reads = READS_PRACTICE.matcher(statement);
                    while (reads.find()) {
                        String alias = reads.group(1) == null ? "" : Pattern.quote(reads.group(1)) + "\\.";
                        if (Pattern.compile("\\b" + alias + "state\\s*(?:=\\s*'ACTIVE'|<>\\s*'DRAFT')")
                                .matcher(statement)
                                .find()) continue;
                        if (EXEMPT.containsKey(name)) exemptSeen.put(name, true);
                        else unnamed.add(name);
                    }
                }
            }
        }
        assertThat(unnamed)
                .as(
                        "native SQL that reads practices must say state = 'ACTIVE' or state <> 'DRAFT', or why the drafts it cannot see never matter")
                .isEmpty();
        assertThat(exemptSeen.keySet())
                .as("an exemption whose class no longer reads practices natively must go")
                .containsExactlyInAnyOrderElementsOf(EXEMPT.keySet());
    }

    @Test
    void shouldNameThePracticeStateOrDraftsInEveryQueryOfThePracticeRepository() {
        assertThat(PracticeRepository.class.getDeclaredMethods())
                .filteredOn(method -> !method.isSynthetic())
                .filteredOn(method -> !method.getName().contains("WithDrafts"))
                .allSatisfy(method -> {
                    var query = method.getAnnotation(Query.class);
                    // Only without a @Query does Spring Data make the condition from the name.
                    if (query == null)
                        assertThat(method.getName())
                                .as("a derived query that returns drafts too, and its name does not say so")
                                .contains("AndState");
                    else
                        assertThat(query.value())
                                .as("%s must leave out DRAFT, or take the state from its caller", method.getName())
                                .containsPattern("\\bp\\.state (?:<> \\S+\\.PracticeState\\.DRAFT|= :state)\\b");
                });
    }

    @Test
    void shouldReadPracticesInNoOtherRepositoryAndThroughNoEntityManager() throws IOException {
        assertThat(classes.stream()
                        .flatMap(type -> type.getMethods().stream())
                        .filter(method -> !method.getOwner().isEquivalentTo(PracticeRepository.class))
                        .filter(method -> method.isAnnotatedWith(Query.class))
                        .filter(method -> READS_ENTITY
                                .matcher(method.getAnnotationOfType(Query.class).value())
                                .find())
                        .map(method -> method.getOwner().getSimpleName() + "." + method.getName()))
                .as(
                        "a query outside PracticeRepository; the exception reads the practices of versions its caller names")
                .containsExactly("PracticeVersionRepository.findWithPracticesAndDrafts");

        var reads = new TreeSet<String>();
        try (var files = Files.walk(SOURCES)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (file.endsWith("PracticeRepository.java") || file.endsWith("PracticeVersionRepository.java"))
                    continue;
                var read = READS_ENTITY.matcher(
                        COMMENT_LINE.matcher(Files.readString(file)).replaceAll(""));
                while (read.find()) reads.add(file.getFileName() + ": " + read.group());
            }
        }
        assertThat(reads)
                .as("a read of practices outside the two repositories above")
                .isEmpty();
    }

    /**
     * They read every state, and their names cannot say so. A method reference names the interface that the repository
     * extends, and not the repository, so one counts too in a class that uses this repository.
     */
    @Test
    void shouldUseNoInheritedReadOfPracticesWithoutAReason() {
        var declared = Arrays.stream(PracticeRepository.class.getDeclaredMethods())
                .map(Method::getName)
                .collect(Collectors.toSet());
        var repository = classes.get(PracticeRepository.class);
        var interfaces = repository.getAllRawInterfaces();
        assertThat(classes.stream()
                        .flatMap(type -> type.getAccessesFromSelf().stream())
                        .filter(access -> access.getTargetOwner().equals(repository)
                                || (interfaces.contains(access.getTargetOwner())
                                        && access.getOriginOwner().getDirectDependenciesFromSelf().stream()
                                                .anyMatch(dependency -> dependency
                                                        .getTargetClass()
                                                        .equals(repository))))
                        .filter(access ->
                                !declared.contains(access.getName()) && !INHERITED_WRITES.contains(access.getName()))
                        .map(access -> access.getOrigin().getFullName() + " reads " + access.getName()))
                .containsExactlyInAnyOrderElementsOf(INHERITED_READS.keySet());
    }

    /** A collection of practices would hold drafts too, and no query of the repository could leave them out. */
    @Test
    void shouldLeadToPracticesOnlyFromTheirVersions() {
        assertThat(classes.stream()
                        .filter(type -> type.isAnnotatedWith(Entity.class))
                        .flatMap(type -> type.getFields().stream())
                        .filter(field -> field.getAllInvolvedRawTypes().stream()
                                .anyMatch(type -> type.isEquivalentTo(Practice.class)))
                        .map(JavaField::getFullName))
                .containsExactly(PracticeVersion.class.getName() + ".practice");
    }

    /** An enabled filter makes Hibernate plan each JPQL query of the session again on every call, whatever it reads. */
    @Test
    void shouldEnableNoHibernateFilter() throws IOException {
        try (var files = Files.walk(SOURCES)) {
            assertThat(files.filter(path -> path.toString().endsWith(".java")))
                    .allSatisfy(file -> assertThat(Files.readString(file))
                            .doesNotContain("autoEnabled = true")
                            .doesNotContain(".enableFilter("));
        }
    }
}
