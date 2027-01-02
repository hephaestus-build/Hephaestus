/**
 * What people work toward: the programs that a workspace publishes, the steps that a person changes for themself, and
 * the goals of each person.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Plans",
        allowedDependencies = {
            "accounts::access",
            "accounts::auth-spi",
            "learning::entries",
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
