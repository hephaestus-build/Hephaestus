/**
 * Agent Runs — dispatches each run of a review, a conversation turn or a draft, and serves the gateway of its sandbox.
 *
 * <p>A review's job waits on its agent run (ADR 0079): the server dispatches each due run's
 * sandbox, and the sandbox claims and runs it through the gateway.
 *
 * <p>Each type that another module uses names its interface, without the types of its signatures: annotate a type with
 * {@code propagate = false} (ADR 0188).
 */
@ApplicationModule(
        displayName = "Agent Runs",
        allowedDependencies = {
            "accounts::authority",
            "accounts::authority-spi",
            "accounts::person-data",
            "platform::errors",
            "platform::evaluation",
            "platform::image",
            "platform::logging",
            "platform::persistence",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "work::evidence",
            "work::evidence-capture",
            "workspaces::authority",
            "workspaces::authority-spi",
            "workspaces::contract",
            "workspaces::spi",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.agentruns;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
