package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRoute;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * A person's route that carries the sandbox marker by mistake, as {@link ModelAssignmentController} would with it. It
 * lives outside the gateway advice's base packages, so only the marker can select it. {@code AgentGatewayErrorsScopeTest}
 * must find it. It is no controller, so no scan of the application's controllers registers it.
 */
@SandboxRoute
@RequestMapping("/model-assignments")
public final class SandboxMarkedPersonRoute {}
