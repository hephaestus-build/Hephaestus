/** Account identities, sign-in, preferences and account lifecycle. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Accounts",
        allowedDependencies = {
            "core",
            "core::account-audit-export",
            "core::account-deletion",
            "core::audit-accounts",
            "core::auth-audit",
            "core::auth-spi",
            "core::authority-spi",
            "core::current-account",
            "core::event",
            "core::exception",
            "core::mcp-call-grant",
            "core::mcp-spi",
            "core::person-data",
            "core::runtime",
            "core::security",
            "core::web",
            "core::webapp",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.accounts;
