package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;

/** Lets a webhook test record who merged as a read of the merge request does. */
public final class ReadinessFixture {
    private ReadinessFixture() {}

    public static boolean recordMerger(
            GitLabMergeRequestReadiness readiness, MergeRequest mergeRequest, GitLabUserLookup merger) {
        return readiness.fillUnknownMerge(mergeRequest, merger, null, null);
    }
}
