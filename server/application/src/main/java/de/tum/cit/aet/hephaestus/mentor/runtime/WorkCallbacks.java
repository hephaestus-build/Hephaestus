package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import java.time.Clock;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * What the session of one work item asks of Java. It acts for nobody: it goes on while the workspace is active and has
 * its practices on, with the model of the reviews. What it may read of the item and its people, the database decides at
 * each call.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class WorkCallbacks implements SessionCallbacks {
    private static final String OWNER = "session:";

    private final Members members;
    private final Clock clock;
    private final SessionModel models;
    private final SessionCalls calls;

    @Override
    public String kind() {
        return "work";
    }

    private ServingAnswer.Go hold(long workspace) {
        var answer = members.mayServeHeld(
                new Members.Work(workspace, new Members.Nobody(), ServingUse.STARTED_REVIEW, clock.instant()));
        if (answer instanceof ServingAnswer.Wait) throw new IllegalStateException("The workspace is busy or paused");
        if (!(answer instanceof ServingAnswer.Go go)) throw new SecurityException();
        return go;
    }

    private ModelRoute route(long workspace, ServingAnswer.Go go) {
        return models.route(workspace, RunModelUse.PRACTICE_REVIEW, null, go.models());
    }

    @Override
    @Transactional
    public JsonNode pay(Binding b, String op, Function<ModelRoute, JsonNode> charge) {
        return charge.apply(route(b.workspace(), hold(b.workspace())));
    }

    @Override
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        long workspace = b.workspace();
        return calls.invoke(
                new SessionCalls.Caller(
                        workspace,
                        b.owner().substring(OWNER.length()),
                        () -> hold(workspace),
                        go -> route(workspace, go)),
                op,
                body);
    }
}
