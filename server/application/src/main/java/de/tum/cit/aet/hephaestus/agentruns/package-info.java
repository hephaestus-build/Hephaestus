/**
 * Agent Runs — the stored runs of reviews, conversation turns and drafts, and what they record about models and usage.
 *
 * <p>Each type that another module uses names its interface, without the types of its signatures: annotate a type with
 * {@code propagate = false} (ADR 0188).
 */
@ApplicationModule(
        displayName = "Agent Runs",
        allowedDependencies = {
            "accounts::authority",
            "accounts::person-data",
            "platform::errors",
            "platform::image",
            "platform::logging",
            "platform::runtime",
            "platform::security",
            "platform::tenancy",
            "platform::time",
            "work::evidence",
            "workspaces::authority-spi",
            "workspaces::contract",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.agentruns;

import org.jspecify.annotations.NullMarked;
import org.springframework.modulith.ApplicationModule;
