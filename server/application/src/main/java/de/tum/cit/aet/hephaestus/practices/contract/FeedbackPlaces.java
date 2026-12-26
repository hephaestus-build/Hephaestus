package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a practice's feedback may appear, from its feedback mode (ADR 0137 decisions 3, 4 and 8). Every writer reads
 * this one rule; the delivery gate enforces it.
 *
 * <p>Until a practice stores its own destinations, they follow from the mode and from whether a work copy is on.
 *
 * @param destinations the places its feedback may appear at all
 * @param onlyOnRequest its feedback appears there only after the person asks, never unasked
 * @param stopped an admin stopped the practice, so it has no place now
 */
public record FeedbackPlaces(
        FeedbackMode mode, Set<FeedbackDestination> destinations, boolean onlyOnRequest, boolean stopped) {
    public FeedbackPlaces {
        destinations = Set.copyOf(destinations);
    }

    /** The places the mode alone gives. A writer of feedback reads the effective places from the query instead. */
    public static FeedbackPlaces of(FeedbackMode mode) {
        return of(mode, true);
    }

    /**
     * The places of {@code mode} when a work copy is {@code workCopyOn} or not. Off drops only
     * {@link FeedbackDestination#ON_WORK}: the practice page and the conversation stay, and so does what the result
     * counts for ({@link #countsForGrowth()}).
     */
    public static FeedbackPlaces of(FeedbackMode mode, boolean workCopyOn) {
        return switch (mode) {
            case OFF -> new FeedbackPlaces(mode, Set.of(), false, false);
            case ON_REQUEST -> new FeedbackPlaces(mode, privatePlaces(), true, false);
            case AUTOMATIC ->
                new FeedbackPlaces(
                        mode, workCopyOn ? EnumSet.allOf(FeedbackDestination.class) : privatePlaces(), false, false);
        };
    }

    private static Set<FeedbackDestination> privatePlaces() {
        return EnumSet.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION);
    }

    /** The places of a stopped practice: none. It keeps its mode, so a resume opens the same places again. */
    public static FeedbackPlaces stopped(FeedbackMode mode) {
        return new FeedbackPlaces(mode, Set.of(), false, true);
    }

    /** Whether the practice allows a comment on the work. */
    public boolean allowsOnWork() {
        return allowsUnasked(FeedbackDestination.ON_WORK);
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
