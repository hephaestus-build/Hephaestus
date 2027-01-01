package de.tum.cit.aet.hephaestus.context.queries.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FigJamDetailDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.MergeRequestDetailDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.PullRequestDetailDTO;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface WorkDetailReader {
    Page FIRST = new Page(0, 100);

    /** Recheck this exact origin and revision. Return empty for other tools and unreadable work. */
    Optional<Detail> detail(
            ItemRef item, long accountId, ProviderReference.Visible reference, @Nullable String revision);

    /** Each continuation has the same access checks as opening this item. */
    default Optional<HistoryPage> history(
            ItemRef item, long accountId, ProviderReference.Visible reference, @Nullable String revision, Page page) {
        return detail(item, accountId, reference, revision)
                .filter(detail -> !detail.earlier())
                .map(detail -> HistoryPage.slice(detail.history(), page));
    }

    record HistoryPage(List<SourceOccurrenceDTO> events, boolean earlier) {
        public static HistoryPage slice(List<SourceOccurrenceDTO> all, Page page) {
            return new HistoryPage(
                    all.stream().skip(page.offset()).limit(page.limit()).toList(),
                    all.size() > page.offset() + page.limit());
        }
    }

    /** Only the matching tool contributes detail. {@code earlier} says that this reader may see older events too. */
    record Detail(
            List<SourceOccurrenceDTO> history,
            boolean earlier,
            @Nullable PullRequestDetailDTO github,
            @Nullable MergeRequestDetailDTO gitlab,
            @Nullable FigJamDetailDTO figma) {
        public Detail preview() {
            if (history.size() <= FIRST.limit()) return this;
            return new Detail(history.subList(0, FIRST.limit()), true, github, gitlab, figma);
        }
    }
}
