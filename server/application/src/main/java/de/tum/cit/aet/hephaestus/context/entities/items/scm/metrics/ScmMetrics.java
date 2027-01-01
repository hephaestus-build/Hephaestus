package de.tum.cit.aet.hephaestus.context.entities.items.scm.metrics;

public final class ScmMetrics {

    public static final String GIT_CACHE_BYTES = "git.cache.bytes";
    public static final String GIT_CACHE_LIMIT_BYTES = "git.cache.limit.bytes";
    public static final String GIT_MIRROR_EVICTIONS = "git.mirror.evictions";
    public static final String GIT_FETCH_STOPPED = "git.fetch.stopped";
    public static final String DISCUSSION_READS = "evidence.discussion.reads";
    public static final String EVIDENCE_CHECKOUT_COPIES = "evidence.checkout.copies";
    public static final String COMMIT_IDENTITY_RESOLUTIONS = "commit.identity.resolutions";
    public static final String COMMIT_IDENTITY_LINK_CHANGES = "commit.identity.link.changes";
    /** Emails that a connection can ask about now. */
    public static final String COMMIT_IDENTITY_PENDING = "commit.identity.pending";
    /** Emails of repositories that no usable connection reads now. They wait and spend no attempt. */
    public static final String COMMIT_IDENTITY_WAITING_FOR_CONNECTION = "commit.identity.waiting.for.connection";
    /** Erased identities whose restored mirror profile or memberships the restricted-identity sweep removed. */
    public static final String PERSON_DATA_REERASED = "person.data.reerased";
    /** Seconds since the restricted-identity sweep last finished a pass. */
    public static final String PERSON_DATA_RESTRICTED_SWEEP_LAST_SUCCESS =
            "person.data.restricted.sweep.last.success.seconds";

    /** Deletion sweeps that deleted nothing because the provider's listing or the right to write was not proven. */
    public static final String DELETION_SWEEPS_SKIPPED = "scm.deletion_sweep.skipped";

    private ScmMetrics() {}
}
