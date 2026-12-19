package de.tum.cit.aet.hephaestus.reviews.practices.scan.dto;

/** Whether a scan's repository is public on its provider now; only a public one exports (ADR 0125 decision 7). */
public enum ScanRepositoryVisibility {
    /** Public, and a sync confirmed that recently. */
    PUBLIC,
    /** Private or internal, gone from the provider, or not a repository. */
    NOT_PUBLIC,
    /** Stored as public, but no recent sync confirmed it. */
    UNCONFIRMED
}
