package de.tum.cit.aet.hephaestus.architecture;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.modulith.events.ApplicationModuleListener;

/**
 * Checks the changelog that the move tool generated for each move, not the fixture that drives
 * {@code EventPublicationMigrationIntegrationTest}. That test runs real SQL against the rows that the fixture
 * lists. A pair that the fixture omits goes unrun there, and a class that the changelog omits goes unnoticed.
 * This test reads the changelog and the compiled listeners, so it names both gaps. It needs no database.
 */
class PublicationMoveChangelogTest extends HephaestusArchitectureTest {

    private static final String ROOT = "de.tum.cit.aet.hephaestus.";
    private static final Pattern PAIR = Pattern.compile("\\('([^']+)', '([^']+)'\\)");
    /** The arguments of a string_agg call, with one level of nested parentheses. */
    private static final Pattern AGGREGATE = Pattern.compile("string_agg\\(((?:[^()]|\\([^()]*\\))*)\\)");

    // A listener that arrives after a move never had an old name, so a later one would fail this check. It covers only
    // the pilot. The fixture of the other move comes from the listeners on both sides of that move.
    @Test
    void shouldRenameExactlyTheClassesThatTheStoredDeliveriesNameWhenThePilotMoves() throws IOException {
        var forward = pairs(sections("pilot")[0]);
        var participants = new TreeSet<String>();
        for (JavaClass type : classes) {
            for (JavaMethod method : type.getMethods()) {
                if (method.isAnnotatedWith(ApplicationModuleListener.class)) {
                    // The registry stores the owner and the event: one of the two may have moved.
                    participants.add(type.getFullName());
                    method.getRawParameterTypes().forEach(parameter -> participants.add(parameter.getFullName()));
                }
            }
        }
        participants.removeIf(name -> !isPilot(name));

        assertThat(new TreeSet<>(forward.values()))
                .as("classes that a stored delivery names, which moved into accounts or operations")
                .isEqualTo(participants);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pilot", "all"})
    void shouldMoveOnlyThePackageOfEachRenamedClass(String move) throws IOException {
        var forward = pairs(sections(move)[0]);
        var existing = new TreeSet<String>();
        classesWithTests.forEach(type -> existing.add(type.getFullName()));

        assertThat(forward).isNotEmpty();
        forward.forEach((before, after) -> {
            assertThat(after.substring(after.lastIndexOf('.')))
                    .as("%s keeps its simple name", before)
                    .isEqualTo(before.substring(before.lastIndexOf('.')));
            assertThat(existing)
                    .as("the class that %s names after the move", before)
                    .contains(after);
            assertThat(existing).as("the old name of %s", after).doesNotContain(before);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"pilot", "all"})
    void shouldRestoreTheOldNamesWhenTheChangelogRollsBack(String move) throws IOException {
        var sections = sections(move);
        var forward = pairs(sections[0]);
        var rollback = pairs(sections[1]);

        var inverse = new TreeMap<String, String>();
        forward.forEach((before, after) -> inverse.put(after, before));
        assertThat(rollback)
                .as("the rollback maps each new name to the old one")
                .isEqualTo(inverse);
        // Both blocks must read and write the same rows with the same rules. The rollback block is
        // nested one level deeper, so only the indentation before its closing CDATA marker differs.
        assertThat(sql(sections[1]).stripTrailing().replaceAll(PAIR.pattern(), "()"))
                .isEqualTo(sql(sections[0]).stripTrailing().replaceAll(PAIR.pattern(), "()"));
    }

    // PostgreSQL does not promise the input order of an aggregate. A plan can keep the parts in order without the
    // clause, so a database run alone cannot show that it is missing.
    @ParameterizedTest
    @ValueSource(strings = {"pilot", "all"})
    void shouldJoinTheTokensOfEachListenerIdInTheirOriginalOrderInBothDirections(String move) throws IOException {
        for (String section : sections(move)) {
            assertTokensInOrder(sql(section));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"pilot", "all"})
    void shouldRejectAChangelogThatJoinsTheTokensWithoutTheirOrder(String move) throws IOException {
        for (String section : sections(move)) {
            String sql = sql(section);
            String unordered = sql.replace(" ORDER BY pos)", ")");
            assertThat(unordered).isNotEqualTo(sql);
            assertThatThrownBy(() -> assertTokensInOrder(unordered))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("ORDER BY pos");
        }
    }

    private static void assertTokensInOrder(String sql) {
        var aggregates =
                AGGREGATE.matcher(sql).results().map(result -> result.group(1)).toList();
        assertThat(aggregates)
                .as("the aggregate that joins the parts of a listener ID")
                .hasSize(1);
        assertThat(aggregates)
                .as("each aggregate joins the parts ORDER BY pos")
                .allMatch(arguments -> arguments.endsWith(" ORDER BY pos"));
        assertThat(sql).as("pos is the position of each part").contains("WITH ORDINALITY AS parts(part, pos)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"pilot", "all"})
    void shouldRunEveryRenamedClassThroughTheFixtureThatExecutesTheChangelog(String move) throws IOException {
        var forward = pairs(sections(move)[0]);
        var fixture = new TreeSet<String>();
        new ClassPathResource("db/publication-moves/" + move + ".txt")
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .forEach(line -> {
                    var names = line.split(" ");
                    assertThat(names).as(line).hasSize(4);
                    // After the move: the listener method and the event. The listener's owner is the method's class.
                    fixture.add(ROOT + names[2].substring(0, names[2].lastIndexOf('.')));
                    fixture.add(ROOT + names[3]);
                });

        assertThat(fixture)
                .as("renamed classes that no fixture row runs through the SQL")
                .containsAll(forward.values());
    }

    private static boolean isPilot(String name) {
        return name.startsWith(ROOT + "accounts.") || name.startsWith(ROOT + "operations.");
    }

    // The forward statement, then the rollback statement.
    private static String[] sections(String move) throws IOException {
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-move-" + move + ".xml");
        assertThat(files).as("the generated changelog of the move %s", move).hasSize(1);
        String xml = files[0].getContentAsString(StandardCharsets.UTF_8);
        String[] parts = xml.split("<rollback>");
        assertThat(parts).hasSize(2);
        return parts;
    }

    private static String sql(String section) {
        return section.substring(section.indexOf("<![CDATA["), section.indexOf("]]>"));
    }

    private static Map<String, String> pairs(String section) {
        var found = new LinkedHashMap<String, String>();
        var matcher = PAIR.matcher(sql(section));
        while (matcher.find()) {
            assertThat(found.put(requireNonNull(matcher.group(1)), requireNonNull(matcher.group(2))))
                    .as("a class that the changelog renames twice")
                    .isNull();
        }
        return new TreeMap<>(found);
    }
}
