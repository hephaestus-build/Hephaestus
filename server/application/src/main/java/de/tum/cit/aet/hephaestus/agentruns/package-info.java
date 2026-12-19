/**
 * Agent Runs — dispatches each run of a review, a conversation turn or a draft, and serves the gateway of its sandbox.
 *
 * <p>A review's job waits on its agent run (ADR 0079): the server dispatches each due run's
 * sandbox, and the sandbox claims and runs it through the gateway.
 *
 * <p>Open while it shares a cycle with AI Models, Mentor and Reviews (ADR 0188).
 *
 * <p>The target map of ADR 0188 has no dependency on AI Models, Mentor and Reviews. Remove these grants with their last
 * callers.
 */
@ApplicationModule(
        displayName = "Agent Runs",
        type = ApplicationModule.Type.OPEN,
        allowedDependencies = {
            "core",
            "core::action",
            "accounts::auth-ratelimit",
            "accounts::auth-reference",
            "accounts::auth-types",
            "core::authority",
            "core::authority-spi",
            "core::config-audit-spi",
            "core::event",
            "core::exception",
            "core::image",
            "core::lock",
            "core::logging",
            "core::person-data",
            "core::proxy",
            "core::runtime",
            "core::security",
            "core::web",
            "work::evidence",
            "work::evidence-capture",
            "integration.core",
            "integration.core::framework",
            "work::items",
            "integration.core::review-metrics",
            "work::spi",
            "mentor::conversation",
            "mentor::conversation-spi",
            "mentor::conversation-turn",
            "mentor::practices-spi",
            "reviews::spi",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::spi",
            "aimodels",
            "mentor",
            "observability",
            "reviews",
            "work",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.agentruns;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
