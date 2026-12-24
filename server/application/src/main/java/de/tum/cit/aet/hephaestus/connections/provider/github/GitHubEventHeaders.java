package de.tum.cit.aet.hephaestus.connections.provider.github;

/** What a stored GitHub event keeps about its items, beside the content. Stored rows carry these names, so they stay. */
public interface GitHubEventHeaders {
    /**
     * Each issue and comment that the event has as a whole, and the repositories of its work, with commas between them. So
     * the deletion of an item ends the events that would store it later. A deletion names neither its repository nor a
     * pinned comment. The first event of a transferred issue does not name the old issue, because
     * the new one has the same words.
     */
    String ITEMS = "Hephaestus-GitHub-Items";

    static String issue(long id) {
        return "issue:" + id;
    }

    static String issueComment(long id) {
        return "issue-comment:" + id;
    }

    static String reviewComment(long id) {
        return "review-comment:" + id;
    }

    static String repository(long id) {
        return "repository:" + id;
    }
}
