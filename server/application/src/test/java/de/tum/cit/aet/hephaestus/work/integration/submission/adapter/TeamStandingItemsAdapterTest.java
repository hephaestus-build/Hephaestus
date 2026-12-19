package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamStandingItems.StandingItem;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TeamStandingItemsAdapterTest extends BaseUnitTest {
    private final TeamItems items = mock(TeamItems.class);
    private final TeamStandingItemsAdapter adapter = new TeamStandingItemsAdapter(items);
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    // The admin list relies on the order: by team, then newest first.
    @Test
    void shouldKeepTheOrderAndValuesOfTheStandingItems() {
        when(items.newestStandingItems(2L, List.of(first, second), 21))
                .thenReturn(List.of(
                        new TeamItems.StandingItem(first, 9L, "team.design"),
                        new TeamItems.StandingItem(first, 8L, "team.design"),
                        new TeamItems.StandingItem(second, 7L, "team.code")));

        assertThat(adapter.newest(2L, List.of(first, second), 21))
                .containsExactly(
                        new StandingItem(first, 9L, "team.design"),
                        new StandingItem(first, 8L, "team.design"),
                        new StandingItem(second, 7L, "team.code"));
    }

    @Test
    void shouldReturnTheNewestSubmissionOfEachTeam() {
        Instant submitted = Instant.parse("2026-12-18T10:00:00Z");
        when(items.newestSubmissions(2L, List.of(first, second))).thenReturn(Map.of(first, submitted));

        assertThat(adapter.newestSubmissions(2L, List.of(first, second))).containsExactly(Map.entry(first, submitted));
    }
}
