package de.tum.cit.aet.hephaestus.ai.contract;

import java.util.Set;
import java.util.UUID;

/** Reviews with feedback for this account even before their first call. */
public interface PersonalConversations {
    Set<UUID> reviewIds(long accountId);
}
