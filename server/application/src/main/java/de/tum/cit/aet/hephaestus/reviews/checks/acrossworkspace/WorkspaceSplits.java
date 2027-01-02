package de.tum.cit.aet.hephaestus.reviews.checks.acrossworkspace;

import de.tum.cit.aet.hephaestus.reviews.checks.acrossworkspace.dto.WorkspaceRangeDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.acrossworkspace.dto.WorkspaceSplitDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.acrossworkspace.dto.WorkspaceSplitPartDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.PracticeStanding;
import java.util.Collection;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** How the page counts developers (ADR 0051): a split per practice group and practice, and a middle half per figure. */
public final class WorkspaceSplits {

    private WorkspaceSplits() {}

    /** A verdict a split counts a part for, in the order the practice profile lists them. */
    public enum Verdict {
        DEVELOPING,
        MIXED,
        STRENGTH;

        /** The verdict a practice standing names, or null for one that is no verdict. */
        public static @Nullable Verdict of(PracticeStanding standing) {
            return switch (standing) {
                case DEVELOPING -> DEVELOPING;
                case MIXED -> MIXED;
                case STRENGTH -> STRENGTH;
                case NOT_OBSERVED, NO_OPPORTUNITY -> null;
            };
        }
    }

    /** The developers at each verdict and with none yet. */
    public record Split(int developing, int mixed, int strength, int noneYet) {}

    /** How the developers with a standing split over their standings in one group or practice, one each. */
    public static Split split(Collection<PracticeStanding> withAStanding) {
        int developing = count(withAStanding, Verdict.DEVELOPING);
        int mixed = count(withAStanding, Verdict.MIXED);
        int strength = count(withAStanding, Verdict.STRENGTH);
        return new Split(developing, mixed, strength, withAStanding.size() - developing - mixed - strength);
    }

    public static WorkspaceSplitDTO shown(Split split) {
        return new WorkspaceSplitDTO(
                List.of(
                        new WorkspaceSplitPartDTO(Verdict.DEVELOPING, split.developing()),
                        new WorkspaceSplitPartDTO(Verdict.MIXED, split.mixed()),
                        new WorkspaceSplitPartDTO(Verdict.STRENGTH, split.strength())),
                split.noneYet(),
                split.developing() + split.mixed() + split.strength() + split.noneYet());
    }

    private static int count(Collection<PracticeStanding> standings, Verdict verdict) {
        return (int) standings.stream()
                .filter(standing -> Verdict.of(standing) == verdict)
                .count();
    }

    /**
     * The middle half of one figure across the developers other than the reader, or null when there is no other. The two
     * quartiles are interpolated linearly and rounded.
     */
    public static @Nullable WorkspaceRangeDTO middleHalf(List<Integer> others) {
        if (others.isEmpty()) return null;
        List<Integer> sorted = others.stream().sorted().toList();
        return new WorkspaceRangeDTO(quartile(sorted, 0.25), quartile(sorted, 0.75));
    }

    private static int quartile(List<Integer> sorted, double fraction) {
        double position = (sorted.size() - 1) * fraction;
        int below = (int) Math.floor(position);
        int above = (int) Math.ceil(position);
        double value = sorted.get(below) + (position - below) * (sorted.get(above) - sorted.get(below));
        return (int) Math.round(value);
    }
}
