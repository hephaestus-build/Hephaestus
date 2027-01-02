package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

import java.util.Optional;

/** Workspace onboarding checks conversation access without calling a model. */
public interface MemberAiReadiness {
    /** @return empty when Hephaestus can answer the account in a conversation now */
    Optional<AiRefusalReason> conversationRefusal(long workspaceId, long accountId);
}
