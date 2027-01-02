package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import java.util.Map;
import java.util.Objects;

/** Stores a discussion as a sync reads it, for a webhook test that compares both. */
public final class ReadDiscussionFixture {
    private ReadDiscussionFixture() {}

    public static void store(
            GitLabDiscussionWriter writer,
            Map<String, Object> node,
            long mergeRequestId,
            long workspaceId,
            long connectionId) {
        writer.store(
                Objects.requireNonNull(ReadDiscussion.from(node)), mergeRequestId, workspaceId, connectionId, null);
    }
}
