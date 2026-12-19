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
            "accounts::auth-spi",
            "core::auth-spi",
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
            "evidence",
            "evidence::capture",
            "integration.core",
            "integration.core::framework",
            "integration.core::items",
            "integration.core::review-metrics",
            "integration.core::spi",
            "mentor::spi",
            "conversation",
            "conversation::spi",
            "practices",
            "practices::admission",
            "practices::feedback-text",
            "practices::model",
            "practices::review",
            "practices::spi",
            "workspace",
            "workspace::authorization",
            "workspace::context",
            "workspace::spi",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.agent;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
