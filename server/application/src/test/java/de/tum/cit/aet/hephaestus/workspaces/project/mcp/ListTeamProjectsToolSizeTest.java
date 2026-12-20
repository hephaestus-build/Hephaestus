package de.tum.cit.aet.hephaestus.workspaces.project.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.mcp.McpResultSize;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A full page of team projects fits the size budget of {@link McpResultSize} in the worst case. Every team has a name
 * of 100 four-byte characters, the longest submission time, a setup of 20 practices with the longest slugs, and as
 * many items as the tool lists, each with a 19-digit id.
 */
@Tag("unit")
class ListTeamProjectsToolSizeTest {

    /** The most practices that an offer of a review setup takes. */
    private static final int SETUP_PRACTICES = 20;

    /** A slug is at most 64 characters. */
    private static final String SLUG = "s".repeat(64);

    /** A team name is at most 100 code points, and one code point is at most four bytes in UTF-8. */
    private static final String NAME = "\uD83D\uDE00".repeat(100);

    @Test
    void shouldFitAPageOfTeamsInTheBudgetWhenEachHasAFullSetupAndItemList() {
        var setup = new ListTeamProjectsTool.ReviewSetup(
                UUID.randomUUID().toString(), Collections.nCopies(SETUP_PRACTICES, SLUG));
        var items = Collections.nCopies(
                ListTeamProjectsTool.ITEMS_PER_TEAM,
                new ListTeamProjectsTool.Item(Long.toString(Long.MAX_VALUE), "team.design"));
        var teams = IntStream.range(0, ListTeamProjectsTool.PAGE_SIZE)
                .mapToObj(index -> new ListTeamProjectsTool.Team(
                        UUID.randomUUID().toString(), NAME, Instant.MAX.toString(), setup, items, true))
                .toList();

        assertThat(NAME.getBytes(StandardCharsets.UTF_8)).hasSize(400);
        assertThat(McpResultSize.bytes(new ListTeamProjectsTool.Result(teams, Integer.MAX_VALUE, true)))
                .isLessThan(McpResultSize.BUDGET_BYTES);
    }
}
