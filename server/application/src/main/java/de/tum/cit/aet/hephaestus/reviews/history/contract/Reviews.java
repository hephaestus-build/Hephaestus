package de.tum.cit.aet.hephaestus.reviews.history.contract;

/** Facts about stored reviews for a caller that checks who may see them. These reads do not grant access. */
public interface Reviews {
    /**
     * The totals of the current organization today. Trials and board reviews count nowhere. The caller decides
     * whether the totals are fit to publish.
     */
    Usage usage();

    /**
     * @param workspaces workspaces with at least one check
     * @param people people with at least one check, each counted once
     * @param work pieces of work with at least one check
     */
    record Usage(long workspaces, long people, long work) {}
}
