/**
 * AI — the instance's models with their keys, prices and budgets, the runs of work that uses a model, and the connection
 * to the runtime.
 *
 * <p>Each type that another module uses names its interface, without the types of its signatures: annotate a type with
 * {@code propagate = false} (ADR 0188).
 */
@ApplicationModule(
        displayName = "AI",
        allowedDependencies = {
            "accounts::access",
            "accounts::audited",
            "accounts::auditlog",
            "accounts::auth-spi",
            "accounts::auth-types",
            "accounts::authority",
            "accounts::person-data",
            "platform::egress",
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
            "workspaces",
            "workspaces::authority-spi",
            "workspaces::authorization",
            "workspaces::context",
            "workspaces::contract",
            "workspaces::spi",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.ai;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
