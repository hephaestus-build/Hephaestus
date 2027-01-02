/**
 * What a person keeps with Hephaestus in their own words. The profile goes with the account to every workspace: how
 * they want feedback, and their own note. Only the owner's route, the owner's export and the private answers to the
 * person read its words. How they want feedback also reaches the session that writes to them on shared work, which keeps no copy.
 */
@org.springframework.modulith.ApplicationModule(
        displayName = "Profile",
        allowedDependencies = {
            "accounts::access",
            "learning::entries",
            "platform::audited",
            "platform::person-data",
            "platform::runtime",
            "platform::tenancy",
            "platform::web",
        })
@NullMarked
package de.tum.cit.aet.hephaestus.profile;

import org.jspecify.annotations.NullMarked;
