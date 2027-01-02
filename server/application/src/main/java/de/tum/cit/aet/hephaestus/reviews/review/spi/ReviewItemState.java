package de.tum.cit.aet.hephaestus.reviews.review.spi;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public enum ReviewItemState implements Lifecycle<ReviewItemState> {
    LISTED,
    JUDGED,
    WITHHELD,
    TRIED;

    private static final Map<ReviewItemState, Set<ReviewItemState>> LEGAL = Map.of(
            LISTED, Set.of(JUDGED, WITHHELD, TRIED),
            JUDGED, Set.of(),
            WITHHELD, Set.of(),
            TRIED, Set.of());

    @Override
    public boolean canTransitionTo(ReviewItemState next) {
        return Objects.requireNonNull(LEGAL.get(this)).contains(next);
    }
}
