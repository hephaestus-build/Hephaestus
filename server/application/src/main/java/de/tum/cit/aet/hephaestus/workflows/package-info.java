/**
 * Workflows dispatches runs, serves the sandbox gateway, and authorizes and meters model calls.
 *
 * <p>A review's job waits on its agent run (ADR 0079): the server dispatches each due run's
 * sandbox, and the sandbox claims and runs it through the gateway.
 *
 * <p>Each type that another module uses names its interface, without the types of its signatures: annotate a type with
 * {@code propagate = false} (ADR 0188).
 */
@ApplicationModule(
        displayName = "Workflows",
        allowedDependencies = {
            "accounts::access",
            "accounts::audited",
            "accounts::auditlog",
            "accounts::auth-ratelimit",
            "accounts::auth-spi",
            "accounts::auth-types",
            "accounts::authority",
            "accounts::authority-spi",
            "accounts::person-data",
            "platform::cache",
            "platform::errors",
            "platform::evaluation",
            "platform::http",
            "platform::image",
            "platform::logging",
            "platform::persistence",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "platform::web",
            "work::evidence",
            "work::evidence-capture",
            "workspaces",
            "workspaces::authority",
            "workspaces::authority-spi",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::spi",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.workflows;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
