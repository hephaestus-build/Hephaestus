package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The model that a session is bound to now. A session opens its conversations again when the answer changes. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionModel {
    private final RunModelRoutes routes;
    private final RunModelAdmission models;

    ModelRoute route(long workspace, RunModelUse use, @Nullable Long account, Set<DataHandlingTier> allowed) {
        return find(workspace, use, account, allowed).orElseThrow(SessionModel::unbound);
    }

    /** {@link #route}, or empty when the session has no model now. */
    Optional<ModelRoute> find(long workspace, RunModelUse use, @Nullable Long account, Set<DataHandlingTier> allowed) {
        return routes.route(workspace, use, account).filter(route -> allowed.contains(route.tier()));
    }

    /** The model of the route, as its provider names it. */
    Optional<String> name(ModelRoute route) {
        return models.pinIfAvailable(route).map(ModelPin::upstreamModelId);
    }

    /** The ID and the digest are those of the grant that pays for a call. The sizes are the model's own, in tokens. */
    ObjectNode describe(ModelRoute route) {
        var pin = models.pinIfAvailable(route).orElseThrow(SessionModel::unbound);
        var context = pin.contextWindow();
        var output = pin.maxOutputTokens();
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

    static IllegalArgumentException unbound() {
        return new IllegalArgumentException("unbound");
    }
}
