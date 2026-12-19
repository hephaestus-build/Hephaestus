/**
 * Work that a project team submits for review: the item, its immutable versions and how they end (ADR 0165). It judges
 * nothing, and Practice Review does not depend on it.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Integration · Submission",
        allowedDependencies = {
            "core",
            "accounts::auth-spi",
            "core::config-audit-spi",
            "core::exception",
            "core::person-data",
            "core::runtime",
            "core::security",
            "core::web",
            // The team item source captures submitted versions as review evidence (ADR 0165).
            "evidence",
            "evidence::capture",
            "integration.core::items",
            "integration.core::spi",
            // The team mentor reads the decisions on team items through its own port.
            "mentor::spi",
            "project::spi",
            "workspace::authorization",
            "workspace::context",
            "workspace::spi",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.integration.submission;
