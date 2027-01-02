package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** What a session may still say about a Finding. */
public interface TellableFindings {
    /**
     * The text of each of these versions. A version is missing while its words may not be read, and when an admin turned
     * its Workflow off after the review. The caller has bound the workspace, and decides who may read the text.
     */
    Map<UUID, String> texts(long workspaceId, Collection<UUID> versionIds);
}
