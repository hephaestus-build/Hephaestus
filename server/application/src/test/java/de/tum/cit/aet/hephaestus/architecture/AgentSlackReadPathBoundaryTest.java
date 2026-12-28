package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.mentor.composer.ComposerTranscript;
import de.tum.cit.aet.hephaestus.mentor.job.CompositionInputsRelease;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewJobService;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Guards the structural inversion of the Slack conversation read path (ADR: "invert the Slack conversation
 * read-path off agent's raw-JDBC tunnel").
 *
 * <p>The {@code agent} module consumes settled Slack conversation threads only through the
 * {@code work.chat.item} SPIs ({@code ThreadProjection} / {@code ThreadSourceLiveness} /
 * {@code ThreadCandidateSource}), which {@code mentor.slack} implements. The agent never imports an {@code mentor.slack} type
 * ({@link PracticeReviewModuleBoundaryTest} forbids it for the agent module). The agent must also:
 *
 * <ul>
 *   <li>never open a raw-SQL tunnel back into Slack's private schema through a raw SQL string naming a
 *       {@code slack_*} table — the Modulith import check sees Java imports, not SQL strings. The other tunnel,
 *       {@code JdbcTemplate}, is closed for every module by {@link CodeQualityTest}.</li>
 * </ul>
 *
 * <p>With this in place a column rename in Slack becomes a compile error <em>inside Slack</em>, not a silent
 * runtime break in the agent.
 */
class AgentSlackReadPathBoundaryTest extends HephaestusArchitectureTest {

    /** SQL keyword immediately preceding a Slack table — precise enough to ignore job-metadata JSON keys
     * ({@code "slack_thread_ts"}) and javadoc mentions ({@code {@code slack_thread}}). {@code \\s+} spans newlines
     * so it also catches multi-line text-block SQL. */
    private static final Pattern SLACK_TABLE_IN_SQL =
            Pattern.compile("(?is)\\b(from|join|into|update)\\s+slack_(thread|message|monitored_channel)\\b");

    private static final Path MENTOR = Path.of("src/main/java", (BASE_PACKAGE + ".mentor").replace('.', '/'));

    /** The owner of the tables. It lies inside the Mentor, whose other folders must use its ports. */
    private static final Path SLACK = MENTOR.resolve("slack");

    /** Finds the copies of a person's messages for export and erasure. PersonalDataMapArchTest holds its SQL. */
    private static final Path COPY_ERASURE = Path.of("ConversationToolResultCopyPersonDataStore.java");

    @Test
    @DisplayName("the slack_* SQL detector matches real tunnels and ignores JSON-key / javadoc lookalikes")
    void patternMatchesTunnelsAndIgnoresLookalikes() {
        // Self-test of the guard's regex: if a future weakening made it match nothing (or match the lookalikes
        // vacuously), agentSourcesDoNotNameSlackTablesInSql would silently pass forever. This pins that the detector
        // still fires on a reintroduced raw-SQL Slack tunnel and still ignores the two things that must NOT trip it.
        assertThat(SLACK_TABLE_IN_SQL
                        .matcher("SELECT 1 FROM slack_thread WHERE workspace_id = ?")
                        .find())
                .isTrue();
        assertThat(SLACK_TABLE_IN_SQL.matcher("... JOIN slack_message m ON ...").find())
                .isTrue();
        assertThat(SLACK_TABLE_IN_SQL
                        .matcher("UPDATE slack_monitored_channel SET consent_state = 'ACTIVE'")
                        .find())
                .isTrue();
        assertThat(SLACK_TABLE_IN_SQL
                        .matcher("INSERT INTO slack_message (workspace_id) VALUES (?)")
                        .find())
                .isTrue();

        // Lookalikes that must NOT match: a JSON metadata key and a javadoc {@code} mention.
        assertThat(SLACK_TABLE_IN_SQL
                        .matcher("payload.path(\"slack_thread_ts\").asString()")
                        .find())
                .isFalse();
        assertThat(SLACK_TABLE_IN_SQL
                        .matcher(" * reads the {@code slack_thread} aggregate.")
                        .find())
                .isFalse();
    }

    @Test
    @DisplayName("no agent source names a slack_* table in a raw SQL string")
    void agentSourcesDoNotNameSlackTablesInSql() throws IOException {
        var offenders = new ArrayList<Path>();
        for (Path source : agentSources()) {
            if (source.startsWith(SLACK) || source.endsWith(COPY_ERASURE)) continue;
            if (SLACK_TABLE_IN_SQL.matcher(Files.readString(source)).find()) offenders.add(source);
        }
        assertThat(offenders)
                .as("agent source files must not embed raw SQL against Slack's private tables "
                        + "(slack_thread/slack_message/slack_monitored_channel) — read them through the "
                        + "work.chat.item SPIs implemented by mentor.slack")
                .isEmpty();
    }

    /** Both SQL guards cover the runtime and each owner's agent subtree. Shared roots need only one walk. */
    static List<Path> agentSources() throws IOException {
        Path sources = Path.of("src/main/java");
        var roots = new LinkedHashSet<Path>();
        for (Class<?> marker : List.of(
                AgentCapacityProperties.class,
                ReviewJobService.class,
                LlmModel.class,
                ComposerTranscript.class,
                PreparedEvidence.class,
                CompositionInputsRelease.class)) {
            Path directory = sources.resolve(marker.getPackageName().replace('.', '/'));
            assertThat(directory.resolve(marker.getSimpleName() + ".java")).isRegularFile();
            // The runtime marker is at the root. The other markers are one package below it.
            Path root =
                    marker == AgentCapacityProperties.class ? directory : Objects.requireNonNull(directory.getParent());
            roots.add(root);
        }
        var result = new ArrayList<Path>();
        for (Path root : roots) {
            try (var files = Files.walk(root)) {
                files.filter(path -> path.toString().endsWith(".java")).forEach(result::add);
            }
        }
        assertThat(result).as("agent sources under %s", roots).isNotEmpty();
        return result;
    }
}
