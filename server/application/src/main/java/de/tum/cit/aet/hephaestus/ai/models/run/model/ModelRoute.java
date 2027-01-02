package de.tum.cit.aet.hephaestus.ai.models.run.model;

import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;

/**
 * The workspace's model assignment that serves a run, as the run sees it. AI Models finds the assignment again by its
 * id when it admits the route, so a route grants nothing by itself.
 *
 * @param funding who pays for the run's calls
 * @param tier how the assignment's provider handles the data it receives
 * @param target the model that the assignment routes to now
 */
public record ModelRoute(
        long workspaceId, long assignmentId, UsageFundingSource funding, DataHandlingTier tier, ModelTarget target) {
    /** This route as its admission resolved it: the purse that the frozen price charges, and the model it froze. */
    public ModelRoute admittedAs(AdmittedRunModel admitted) {
        return new ModelRoute(workspaceId, assignmentId, admitted.funding(), tier, admitted.target());
    }
}
