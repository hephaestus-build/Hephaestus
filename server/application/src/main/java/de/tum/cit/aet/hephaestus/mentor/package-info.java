/**
 * Mentor module: the account-owned runtime of the personal mentor (ADR 0120): its typed mailbox, requests, attempts,
 * tasks, callbacks and effects. Transports and evidence adapters reach it only through {@code mentor.spi}.
 *
 * <p>The target map of ADR 0188 has no dependency on AI Models, Connections and Practices. Remove these grants with
 * their last callers.
 */
@ApplicationModule(
        displayName = "Mentor",
        allowedDependencies = {
            "work::evidence",
            "work::evidence-capture",
            // The goal that a check-in follows up and that an answer read, by its id only.
            "accounts::spi",
            "core",
            "core::action",
            "accounts::auth-spi",
            "accounts::auth-types",
            "core::authority-spi",
            // The check-in route's problems and their coded labels.
            "core::exception",
            "core::person-data",
            "core::runtime",
            "core::security",
            "core::web",
            // The contact decisions stop every notification while the instance is in silent mode.
            "core::silent-mode",
            // The team seal takes the team redaction lock before the first guidance entry row it writes.
            "core::team-redaction",
            // A team review's ending posts its fixed line, and an answer's receipt reads its sources, through the
            // conversation's ports.
            // The review keys point at practices: sfk_mentor_event_review and sfk_mentor_request_review.
            "agentruns::proxy",
            "agentruns::run-call",
            "agentruns::run-model",
            "agentruns::run-personal",
            "agentruns::spi",
            "delivery::spi",
            "practices::spi",
            "reviews::spi",
            "reviews::evidence",
            "reviews::jobs",
            "workspaces::practices-spi",
            "workspaces::project-teams",
            // The typed log admits only declared fields and filters the caller's context.
            "workspaces::spi",
            "accounts::auth-dto",
            "agentruns",
            "agentruns::catalog",
            "agentruns::gateway",
            "agentruns::history",
            "agentruns::runs",
            "agentruns::sandbox",
            "agentruns::stage-telemetry",
            "connections::spi",
            "core::auth-spi",
            "core::authority",
            "core::config-audit-spi",
            "core::event",
            "core::lock",
            "core::provenance",
            "delivery",
            "delivery::integration-core-spi",
            "integration.core::framework",
            "integration.core::spi",
            "observability",
            "practices",
            "practices::model",
            "reviews",
            "reviews::admission",
            "reviews::model",
            "reviews::profile",
            "reviews::result",
            "reviews::review",
            "work",
            "work::items",
            "work::spi",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::integration-core-spi",
            "workspaces::review",
            "workspaces::settings",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.mentor;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;

