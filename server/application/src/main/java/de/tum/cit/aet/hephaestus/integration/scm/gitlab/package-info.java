/** GitLab webhook, sync, roster and delivery adapters. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Integration · SCM · GitLab",
        type = org.springframework.modulith.ApplicationModule.Type.OPEN,
        allowedDependencies = {
            "work::activity-spi",
            "core",
            // Reconnect checks throw InvalidInputException, whose message the global advice returns.
            "core::exception",
            // One token check per workspace across servers, held without a transaction (GitLabTokenLifecycleService).
            "core::lock",
            "core::logging",
            "core::person-data",
            // Runtime-role gate (@ConditionalOnServerRole) on the connection-OAuth strategy.
            "core::runtime",
            "core::security",
            // The project list for workspace creation is a CursorPageDTO; hooks register at PublicApiUrls.
            "core::web",
            // Route credentials and token rotation use WebhookProperties; GitLabPreflightService validates URLs.
            "core::webhook",
            "work::evidence",
            "integration.core",
            "integration.core::consumer",
            "connections::events",
            "integration.core::events",
            "reviews::events",
            "integration.core::framework",
            "integration.core::handler",
            "connections::spi",
            "delivery::integration-core-spi",
            "integration.core::spi",
            "work::spi",
            "workspaces::integration-core-spi",
            "integration.core::webhook",
            "integration.scm",
            "integration.scm::events",
            "integration.scm::spi",
            "workspaces",
            // GitLab workspace flows depend on the workspace named sub-surfaces.
            "workspaces::context",
            "workspaces::dto",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration.scm.gitlab;
