@org.springframework.modulith.ApplicationModule(
        displayName = "Product Feedback",
        allowedDependencies = {
            "agent::draft-calls",
            "agent::drafts",
            "core",
            "core::action",
            "accounts::auth-reference",
            "accounts::auth-spi",
            "core::auth-spi",
            "core::current-account",
            "core::event",
            "core::exception",
            "core::person-data",
            "core::runtime",
            "core::web",
            "integration.scm::spi",
            "notification::reports",
            "workspace::context",
            "workspace::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.operations.productfeedback;
