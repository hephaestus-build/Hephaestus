/** Instance settings, release information, product reports and research disclosures. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Operations",
        allowedDependencies = {
            "accounts::auth-spi",
            "aimodels::draft-calls",
            "aimodels::drafts",
            "mentor::conversation",
            "core",
            "core::action",
            "core::auth-audit",
            "core::auth-spi",
            "core::current-account",
            "core::event",
            "core::exception",
            "core::image",
            "core::operator-statement",
            "core::person-data",
            "core::public-activity",
            "core::runtime",
            "core::security",
            "core::silent-mode",
            "core::web",
            "core::webapp-config",
            "integration.scm::spi",
            "delivery::notification-reports",
            "practices",
            "reviews::model",
            "reviews::spi",
            "workspaces::context",
            "workspaces::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.operations;
