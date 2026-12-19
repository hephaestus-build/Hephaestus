package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import org.springframework.web.bind.annotation.PostMapping;

/**
 * A sandbox route that only its handler method maps, without the sandbox marker. It lives outside the gateway advice's
 * base packages, so the advice does not select it. {@code AgentGatewayErrorsScopeTest} must find it. It is no
 * controller, so no scan of the application's controllers registers it.
 */
public final class UnmarkedSandboxMethodRoute {

    @PostMapping("/internal/agent/unmarked")
    public void call() {}
}
