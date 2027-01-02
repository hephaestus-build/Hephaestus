package de.tum.cit.aet.hephaestus.mentoring.sessions.adapter;

import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionRuntime;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class DefaultConversationReadinessQuery implements ConversationReadinessQuery {

    private static final Logger log = LoggerFactory.getLogger(DefaultConversationReadinessQuery.class);

    private final PersonalSessionRuntime runtime;
    private final RunModelRoutes routes;
    private final WorkspaceQueries workspaceQueries;

    DefaultConversationReadinessQuery(
            PersonalSessionRuntime runtime, RunModelRoutes routes, WorkspaceQueries workspaceQueries) {
        this.runtime = runtime;
        this.routes = routes;
        this.workspaceQueries = workspaceQueries;
    }

    @Override
    public boolean isReady(long workspaceId) {
        return ready(workspaceId, () -> servesSomeone(workspaceId));
    }

    @Override
    public boolean answers(long workspaceId, long accountId) {
        return ready(
                workspaceId,
                () -> routes.route(workspaceId, RunModelUse.CONVERSATION, accountId)
                        .isPresent());
    }

    private boolean ready(long workspaceId, BooleanSupplier served) {
        if (!runtime.isPresent()) return false;
        try {
            boolean active = workspaceQueries
                    .findById(workspaceId)
                    .filter(workspace -> workspace.active())
                    .isPresent();
            return active && served.getAsBoolean();
        } catch (RuntimeException exception) {
            log.debug(
                    "Could not resolve conversation readiness: workspaceId={}, error={}",
                    workspaceId,
                    exception.toString());
            return false;
        }
    }

    /** The route for nobody prefers the strictest ready tier, so it is within Cloud when any ready assignment is. */
    private boolean servesSomeone(long workspaceId) {
        return routes.route(workspaceId, RunModelUse.CONVERSATION, null)
                .filter(route -> route.tier().isWithin(DataHandlingTier.CLOUD))
                .isPresent();
    }
}
