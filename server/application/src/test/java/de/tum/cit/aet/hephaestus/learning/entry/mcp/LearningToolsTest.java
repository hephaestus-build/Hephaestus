package de.tum.cit.aet.hephaestus.learning.entry.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpResultSize;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.BundledLearning;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class LearningToolsTest {
    /** A client cuts an answer past its own limit. Each page of a workspace that took the whole catalog fits. */
    @Test
    void shouldFitEveryPageOfTheWholeCatalogInTheBudget() {
        var catalog = new BundledLearning().entries();
        var entries = new ArrayList<LearningTools.Entry>();
        var offered = new ArrayList<LearningCatalogTools.Offered>();
        catalog.forEach((key, entry) -> {
            var text = entry.content().text();
            var helpsWith = catalog.entrySet().stream()
                    .filter(outcome -> outcome.getValue().content().helpedBy().contains(key))
                    .map(Map.Entry::getKey)
                    .toList();
            entries.add(new LearningTools.Entry(
                    key,
                    entry.type().kind().name(),
                    entry.type().name(),
                    text.name(),
                    "ARCHIVED",
                    "CHANGED_HERE",
                    false,
                    Integer.MAX_VALUE,
                    Integer.MAX_VALUE,
                    helpsWith,
                    entry.content().helpedBy()));
            offered.add(new LearningCatalogTools.Offered(
                    key,
                    entry.type().kind().name(),
                    entry.type().name(),
                    text.name(),
                    text.summary(),
                    false,
                    false,
                    entry.content().helpedBy()));
        });

        assertThat(entries).extracting(LearningTools.Entry::kind).contains(LearningKind.OUTCOME.name());
        for (List<?> rows : List.of(entries, offered))
            for (int page = 0; page * LearningTools.PAGE_SIZE < rows.size(); page++)
                assertThat(McpResultSize.bytes(LearningTools.page("rows", rows, Map.of("page", page))
                                .structuredContent()))
                        .as("page %s", page)
                        .isLessThan(McpResultSize.BUDGET_BYTES);
    }
}
