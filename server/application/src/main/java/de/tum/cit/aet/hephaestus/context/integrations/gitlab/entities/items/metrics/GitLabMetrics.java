package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.metrics;

public final class GitLabMetrics {

    public static final String GITLAB_SYNC_ERRORS_TOTAL = "gitlab.sync.errors.total";
    public static final String GITLAB_NOTE_RECONCILIATION_UNVERIFIED = "gitlab.note.reconciliation.unverified";

    /** GitLab items refused because a row of another item holds their number; tagged by provider and path. */
    public static final String SCM_ITEM_IDENTITY_REFUSALS = "scm.item.identity.refusals";

    private GitLabMetrics() {}
}
