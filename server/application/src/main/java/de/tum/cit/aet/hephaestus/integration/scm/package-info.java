/**
 * SCM domain and persistence shared by the GitHub and GitLab adapters. Provider-neutral synchronization
 * lives in {@code scm.sync}; provider-specific behavior belongs in {@code scm.github} or {@code scm.gitlab}.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "SCM",
        type = org.springframework.modulith.ApplicationModule.Type.OPEN,
        allowedDependencies = {
            "config",
            "core",
            "core::action",
            "accounts::auth-reference",
            "accounts::auth-spi",
            "core::auth-spi",
            "accounts::auth-types",
            "core::current-account",
            "core::event",
            "core::exception",
            "core::logging",
            "core::person-data",
            "core::runtime",
            "core::security",
            "core::web",
            "work::evidence",
            "work::evidence-capture",
            "integration.core",
            "integration.core::consumer",
            "integration.core::framework",
            "work::items",
            "integration.core::review-metrics",
            "connections::spi",
            "delivery::integration-core-spi",
            "integration.core::spi",
            "reviews::integration-core-spi",
            "work::spi",
            "workspaces::integration-core-spi",
            "integration.scm.github",
            "integration.scm.gitlab",
            "workspaces",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration.scm;
