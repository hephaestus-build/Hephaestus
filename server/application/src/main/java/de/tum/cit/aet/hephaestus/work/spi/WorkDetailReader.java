package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.MergeRequestDetailDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.PullRequestDetailDTO;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface WorkDetailReader {
    /** Recheck this exact origin and revision. Return empty for other tools and unreadable work. */
    Optional<Detail> detail(
            ItemRef item, long accountId, ProviderReference.Visible reference, @Nullable String revision);

    /** Only the matching tool contributes detail. Count only older events that this reader may see. */
    record Detail(
            List<SourceOccurrenceDTO> history,
            int omitted,
            @Nullable PullRequestDetailDTO github,
            @Nullable MergeRequestDetailDTO gitlab,
            @Nullable DocumentDetailDTO outline,
            @Nullable FigJamDetailDTO figma) {}
}
