package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * One of the owner's admitted records for a personal turn: the owner's own words, never a model's paraphrase. Only
 * the goal is pinned.
 */
public record CommitmentItem(SourceRef ref, String text, boolean pinned) {
    @Override
    public String toString() {
        return "CommitmentItem[pinned=" + pinned + "]";
    }
}
