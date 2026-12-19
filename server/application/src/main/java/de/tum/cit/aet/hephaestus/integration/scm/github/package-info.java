/** GitHub webhook, sync, roster and delivery adapters. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Integration · SCM · GitHub",
        type = org.springframework.modulith.ApplicationModule.Type.OPEN,
        allowedDependencies = {
            "work::activity-spi",
            "core",
            "core::action",
            "accounts::auth-reference",
            "accounts::auth-spi",
            "core::auth-spi",
            "core::logging",
            "core::person-data",
            // Runtime-role gate (@ConditionalOnServerRole) on the connection-OAuth strategy.
            "core::runtime",
            // The signed-in account of the installation adopt, decline and claim endpoints.
            "core::security",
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
            "integration.scm",
            // RepositoryAboutToBeDeletedEvent in scm/domain/repository/events lives behind
            // a NamedInterface so ProjectIntegrityService can subscribe.
            "integration.scm::events",
            "integration.scm::spi",
            "workspaces",
            // An adopted installation's record forgets its purged workspace.
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration.scm.github;
