package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.AgentSlackReadPathBoundaryTest.agentSources;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The module boundary catches Java imports. This check also catches direct SQL reads of the
 * Outline document table that would bypass Work's access checks.
 */
class AgentOutlineReadPathBoundaryTest extends HephaestusArchitectureTest {

    /** SQL keyword immediately preceding the Outline table — precise enough to ignore JSON keys and javadoc
     * mentions ({@code {@code outline.document}}). {@code \\s+} spans newlines so it also catches multi-line
     * text-block SQL. */
    private static final Pattern OUTLINE_TABLE_IN_SQL =
            Pattern.compile("(?is)\\b(from|join|into|update)\\s+outline\\.document\\b");

    /** The owner of the table. It lies inside Work, whose other folders must use its port. */
    private static final Path OUTLINE = Path.of(
            "src/main/java", (BASE_PACKAGE + ".context.entities.items.integrations").replace('.', '/'), "outline");

    @Test
    @DisplayName("the outline.document SQL detector matches real tunnels and ignores JSON-key / javadoc lookalikes")
    void patternMatchesTunnelsAndIgnoresLookalikes() {
        // Self-test of the guard's regex: if a future weakening made it match nothing (or match lookalikes
        // vacuously), agentSourcesDoNotNameOutlineTableInSql would silently pass forever. This pins that the
        // detector still fires on a reintroduced raw-SQL Outline tunnel and still ignores the two things that
        // must NOT trip it.
        assertThat(OUTLINE_TABLE_IN_SQL
                        .matcher("SELECT 1 FROM outline.document WHERE workspace_id = ?")
                        .find())
                .isTrue();
        assertThat(OUTLINE_TABLE_IN_SQL
                        .matcher("... JOIN outline.document d ON ...")
                        .find())
                .isTrue();
        assertThat(OUTLINE_TABLE_IN_SQL
                        .matcher("UPDATE outline.document SET body_markdown = NULL")
                        .find())
                .isTrue();
        assertThat(OUTLINE_TABLE_IN_SQL
                        .matcher("INSERT INTO outline.document (workspace_id) VALUES (?)")
                        .find())
                .isTrue();

        // Lookalikes that must NOT match: a JSON metadata key and a javadoc {@code} mention.
        assertThat(OUTLINE_TABLE_IN_SQL
                        .matcher("payload.path(\"outline_document_id\").asString()")
                        .find())
                .isFalse();
        assertThat(OUTLINE_TABLE_IN_SQL
                        .matcher(" * reads the {@code outline.document} mirror.")
                        .find())
                .isFalse();
    }

    @Test
    @DisplayName("no agent source names the outline.document table in a raw SQL string")
    void agentSourcesDoNotNameOutlineTableInSql() throws IOException {
        var offenders = new ArrayList<Path>();
        for (Path source : agentSources()) {
            if (source.startsWith(OUTLINE)) continue;
            if (OUTLINE_TABLE_IN_SQL.matcher(Files.readString(source)).find()) offenders.add(source);
        }
        assertThat(offenders)
                .as(
                        "agent source files must not embed raw SQL against Outline's private table (outline.document) — "
                                + "read it through the context.entities.items.docs.item SPI implemented by context.integrations.outline.entities.items")
                .isEmpty();
    }
}
