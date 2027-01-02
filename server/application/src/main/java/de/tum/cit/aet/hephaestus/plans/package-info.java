/** Mentoring Plans, the versions a workspace publishes and the milestones that a person changes. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Plans",
        allowedDependencies = {
            "accounts::access",
            "accounts::auth-spi",
            "organizations::authorization",
            "organizations::context",
            "organizations::contract",
            "organizations::spi",
            "platform::audited",
            "platform::auditlog",
            "platform::errors",
            "platform::persistence",
            "platform::person-data",
            "platform::runtime",
            "platform::tenancy",
            "platform::web",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.plans;
