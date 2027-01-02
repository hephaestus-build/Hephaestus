/**
 * What a person keeps with Hephaestus in their own words. The profile goes with the account to every workspace: their
 * goals, how they want feedback, and their own note. A goal can name an outcome of one workspace, and then no other
 * workspace shows it, and only the Mentor of that workspace reads it, until the person keeps the goal as their own. The personal goal of ADR 0157 names the one workspace whose
 * private answers to the person may use it. Only the owner's route, the owner's export and those answers read its words.
 * How they want feedback also reaches the session that writes to them on shared work, which keeps no copy.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Profile",
        allowedDependencies = {
            "accounts::access",
            "learning::entries",
            "organizations::context",
            "organizations::contract",
            "platform::audited",
            "platform::person-data",
            "platform::runtime",
            "platform::tenancy",
            "platform::web",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.profile;

import org.jspecify.annotations.NullMarked;
