package de.tum.cit.aet.hephaestus.agentruns.contract;

import java.util.Set;
import java.util.UUID;

/** Reviews with feedback for this account and its turns, even before their first call. */
public interface PersonalConversations {
    Found of(long accountId);

    record Found(Set<UUID> reviewIds, Set<Turn> turns) {}

    record Turn(UUID id, long workspaceId) {}
}
