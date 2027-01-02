package de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract;

/** An item whose deletion ends the deliveries that could store it again. */
public record GitHubResource(Kind kind, long nativeId) {
    public enum Kind {
        ISSUE,
        ISSUE_COMMENT,
        REVIEW_COMMENT,
        REPOSITORY;

        public GitHubResource withId(long nativeId) {
            return new GitHubResource(this, nativeId);
        }
    }

    /** Indexing and deletion must also match keys that an earlier release stored. */
    public String key() {
        return switch (kind) {
            case ISSUE -> "issue:" + nativeId;
            case ISSUE_COMMENT -> "issue-comment:" + nativeId;
            case REVIEW_COMMENT -> "review-comment:" + nativeId;
            case REPOSITORY -> "repository:" + nativeId;
        };
    }
}
