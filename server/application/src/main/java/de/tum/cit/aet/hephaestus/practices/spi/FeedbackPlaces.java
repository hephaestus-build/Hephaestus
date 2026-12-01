package de.tum.cit.aet.hephaestus.practices.spi;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a practice's feedback may appear, from its feedback mode (ADR 0137 decisions 3, 4 and 8). Every writer reads
 * this one rule; the delivery gate enforces it.
 *
 * <p>Until a practice stores its own destinations, they follow from the mode alone.
 *
 * @param destinations the places its feedback may appear at all
 * @param onlyOnRequest its feedback appears there only after the person asks, never unasked
 */
public record FeedbackPlaces(FeedbackMode mode, Set<FeedbackDestination> destinations, boolean onlyOnRequest) {
    public FeedbackPlaces {
        destinations = Set.copyOf(destinations);
    }

    public static FeedbackPlaces of(FeedbackMode mode) {
        return switch (mode) {
            case OFF -> new FeedbackPlaces(mode, Set.of(), false);
            case ON_REQUEST ->
                new FeedbackPlaces(
                        mode, EnumSet.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION), true);
            case APPROVE_FIRST, AUTOMATIC -> new FeedbackPlaces(mode, EnumSet.allOf(FeedbackDestination.class), false);
        };
    }

    /** Whether Hephaestus may put this practice's feedback there without the person asking. */
    public boolean allowsUnasked(FeedbackDestination destination) {
        return !onlyOnRequest && destinations.contains(destination);
    }

    /** Whether a result sealed in this mode counts toward standing and growth: Off and On request never do. */
    public boolean countsForGrowth() {
        return mode != FeedbackMode.OFF && mode != FeedbackMode.ON_REQUEST;
    }
}
