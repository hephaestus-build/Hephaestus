/** Account identities, sign-in, preferences and account lifecycle. */
@org.springframework.modulith.ApplicationModule(
        displayName = "Accounts",
        allowedDependencies = {
            "platform::audited",
            "platform::auditlog",
            "platform::auth-audit",
            "platform::cache",
            "platform::counts",
            "platform::errors",
            "platform::evaluation",
            "platform::http",
            "platform::metric-names",
            "platform::metrics",
            "platform::persistence",
            "platform::person-data",
            "platform::privacy",
            "platform::ratelimit",
            "platform::row-sweep-key",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "platform::web",
        })
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.accounts;
