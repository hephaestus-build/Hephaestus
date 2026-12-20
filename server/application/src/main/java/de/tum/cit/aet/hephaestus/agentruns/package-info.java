/**
 * Agent Runs — dispatches each run of a review, a conversation turn or a draft, and serves the gateway of its sandbox.
 *
 * <p>A review's job waits on its agent run (ADR 0079): the server dispatches each due run's
 * sandbox, and the sandbox claims and runs it through the gateway.
 *
 * <p>Each type that another module uses names its interface, without the types of its signatures: annotate a type with
 * {@code propagate = false} (ADR 0188).
 */
@ApplicationModule(
        displayName = "Agent Runs",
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
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::spi",
            "observability",
            "work",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.agentruns;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;

