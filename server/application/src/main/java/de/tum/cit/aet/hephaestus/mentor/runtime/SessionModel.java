package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ModelLimits;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** The model that a session is bound to now. A session opens its conversations again when the answer changes. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionModel {
    private final RunModelRoutes routes;
    private final RunModelAdmission models;

    ModelRoute route(long workspace, @Nullable Long account, Set<DataHandlingTier> allowed) {
        return routes.route(workspace, RunModelUse.CONVERSATION, account)
                .filter(route -> allowed.contains(route.tier()))
                .orElseThrow(SessionModel::unbound);
    }

    /** The ID and the digest are those of the grant that pays for a call. The sizes are the model's own, in tokens. */
    JsonNode describe(ModelRoute route) {
        var pin = models.pinIfAvailable(route).orElseThrow(SessionModel::unbound);
        var context = pin.contextWindow();
        var output =
                pin.maxOutputTokens() != null ? pin.maxOutputTokens() : ModelLimits.derivedMaxOutputTokens(context);
        if (context == null || output == null) throw unbound();
        var scope = Objects.requireNonNull(route.target().scope());
        return JsonNodeFactory.instance
                .objectNode()
                .put(
                        "id",
                        scope.name().toLowerCase(Locale.ROOT) + ":"
                                + route.target().modelId())
                .put("digest", CanonicalDigest.sha256Hex(pin.upstreamModelId()))
                .put("context", context)
                .put("maxOutput", output);
    }

    private static IllegalArgumentException unbound() {
        return new IllegalArgumentException("unbound");
    }
}
