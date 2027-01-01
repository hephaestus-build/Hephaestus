package de.tum.cit.aet.hephaestus.platform.privacy.counts;

/** The fewest people, or reviews, that a view needs before it shows how they divide. */
public final class SmallCounts {

    public static final int MINIMUM = 5;

    private SmallCounts() {}

    public static boolean enough(long count) {
        return count >= MINIMUM;
    }
}
