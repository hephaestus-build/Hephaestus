package de.tum.cit.aet.hephaestus.project.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.mcp.McpResultSize;
import java.util.Collections;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A full page of team projects fits the size budget of {@link McpResultSize}, when every team has the longest name, a
 * setup of 20 practices with long slugs, and as many items as the tool lists.
 */
@Tag("unit")
class ListTeamProjectsToolSizeTest {

    /** The most practices that an offer of a review setup takes. */
    private static final int SETUP_PRACTICES = 20;

    private static final String SLUG = "a-practice-slug-of-sixty-characters-which-is-long-for-a-slug";

    @Test
    void shouldFitAPageOfTeamsInTheBudgetWhenEachHasAFullSetupAndItemList() {
        var setup = new ListTeamProjectsTool.ReviewSetup(
                UUID.randomUUID().toString(), Collections.nCopies(SETUP_PRACTICES, SLUG));
        var items = Collections.nCopies(
                ListTeamProjectsTool.ITEMS_PER_TEAM,
                new ListTeamProjectsTool.Item(Long.toString(Long.MAX_VALUE), "team.design"));
        var teams = IntStream.range(0, ListTeamProjectsTool.PAGE_SIZE)
                .mapToObj(index -> new ListTeamProjectsTool.Team(
                        UUID.randomUUID().toString(), "n".repeat(100), setup, items, true))
                .toList();

        assertThat(McpResultSize.bytes(new ListTeamProjectsTool.Result(teams, Integer.MAX_VALUE, true)))
                .isLessThan(McpResultSize.BUDGET_BYTES);
    }
}
