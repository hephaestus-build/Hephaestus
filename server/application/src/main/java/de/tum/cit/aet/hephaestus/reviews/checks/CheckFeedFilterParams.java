package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import jakarta.validation.constraints.Positive;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

public record CheckFeedFilterParams(
        @Nullable String practiceSlug,
        @Nullable String groupSlug,
        @Nullable CheckOutcome outcome,
        @Nullable String itemKind,
        @Positive @Nullable Long itemId,
        @Nullable List<Severity> severity,
        @Nullable Boolean displayableOnly,
        @Nullable CheckSort sort,
        @Nullable Integer page,
        @Nullable Integer size) {
    public Pageable pageable() {
        return PageRequest.of(page == null ? 0 : page, size == null ? 20 : size);
    }

    public CheckFeedQuery toQuery() {
        if (itemKind != null) new ItemKind(itemKind);
        return new CheckFeedQuery(
                practiceSlug,
                groupSlug,
                outcome,
                itemKind,
                itemId,
                severity,
                Boolean.TRUE.equals(displayableOnly),
                sort == null ? CheckSort.NEWEST : sort);
    }
}
