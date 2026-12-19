/**
 * Agent module — LLM-driven sandbox runtime that executes practice review and conversation turns.
 *
 * <p>A review's job waits on its agent run (ADR 0079): the server dispatches each due run's
 * sandbox, and the sandbox claims and runs it through the gateway.
 */
@ApplicationModule(
        displayName = "Agent",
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
            "mentor::spi",
            "mentor::conversation",
            "mentor::conversation-spi",
            "practices",
            "reviews::admission",
            "mentor::feedback-text",
            "mentor::practices-spi",
            "reviews::spi",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::spi",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.agentruns;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
