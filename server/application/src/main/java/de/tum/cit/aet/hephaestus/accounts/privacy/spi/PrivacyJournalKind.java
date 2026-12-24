package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Set;

/** Privacy facts that recovery must reapply, and the identifiers needed to replay each fact. */
public enum PrivacyJournalKind {
    ACCOUNT_ERASED("accountId"),
    PERSON_ERASED("identities", "externalCopiesRemoved"),
    /** A person's erasure passed its Slack reply gate: each frozen reply was deleted or an administrator resolved it. */
    SLACK_REPLIES_SETTLED("identities", "replyDigests"),
    WORKSPACE_PURGED("workspaceId"),
    /** An owner asked for the workspace's deletion. {@code WORKSPACE_PURGED} follows when it ends. */
    WORKSPACE_DELETION_REQUESTED("workspaceId"),
    /**
     * The connection ended. Its data stays until {@code eraseAfter}, which is now for a disconnect.
     * {@code providerResourceCleanupOwed} says whether what it installed at the provider still has to go: false when the provider
     * itself removed the app.
     */
    CONNECTION_REMOVED("workspaceId", "connectionId", "eraseAfter", "providerResourceCleanupOwed"),
    /** The connection was connected again before {@code eraseAfter}, so its data stays. */
    CONNECTION_KEPT("workspaceId", "connectionId"),
    CONNECTION_ERASED("workspaceId", "connectionId"),
    COLLECTION_ERASED("workspaceId", "connectionId", "collectionId"),
    /**
     * An instance admin erased the provider namespace of a purged personal workspace, and the login on these of its
     * connections. The list is empty when only the workspace carried the login.
     */
    NAMESPACE_ERASED("workspaceId", "connectionIds"),
    ENTRY_DELETED("workspaceId", "entryId"),
    /** A developer deleted their whole conversation in a workspace, at {@code through}; the fact lists what it erased. */
    CONVERSATION_DELETED("workspaceId", "accountId", "through"),
    SLACK_CHANNEL_ERASED("workspaceId", "channelId"),
    SLACK_MESSAGE_CHANGED("workspaceId", "messageId", "change"),
    SLACK_PARTICIPANT_WITHDRAWN("workspaceId", "slackTeamId", "scope", "decidedAt"),
    REPOSITORY_REMOVED("workspaceId"),
    SCOPE_ERASED("workspaceId", "scopeId"),
    RECORD_DELETED("recordId"),
    GROWTH_DELETED("growthPointId"),
    SEGMENT_ITEM_FORGOTTEN("entryId", "itemId"),
    TRANSFER_REVOKED("transferId"),
    RECORD_KEPT_OUT("recordId", "workspaceId"),
    SPACE_EXCLUDED("accountId", "workspaceId"),
    TRANSFER_RECALLED("transferId"),
    SUPPORT_SHARE_REVOKED("shareId"),
    DRIVER_BINDING_REVOKED("bindingId"),
    WORKSPACE_POLICY_NARROWED("workspaceId", "policy", "value"),
    MEMBERSHIP_ENDED("accountId", "workspaceId"),
    ACCOUNT_SUSPENDED("accountId"),
    SESSION_REVOKED("accountId", "through", "target"),
    CONSENT_WITHDRAWN("accountId", "consentId"),
    /** An instance admin deleted a login provider. Recovery turns it off, so nobody signs in through it again. */
    LOGIN_PROVIDER_DELETED("loginProviderId"),
    /**
     * A person chose less AI than before, or first chose No AI or In-house, at {@code decidedAt}. A choice that permits
     * more is no privacy fact.
     */
    AI_CHOICE_NARROWED("accountId", "choice", "decidedAt"),
    RESEARCH_DATASET_RELEASED("datasetId", "workspaceId", "receiptDigest", "releasedAt", "useUntil", "subjectLinks"),
    RESEARCH_REMOVAL_OWED("datasetId", "rowKey", "reason"),
    RESEARCH_REMOVAL_RECORDED("datasetId", "rowKeys", "removedAt"),
    RESEARCH_MAPPING_ERASED("datasetId", "closure", "closedAt"),
    EXPERIMENT_WITHDRAWN("experimentId", "enrolmentId"),
    EXPERIMENT_KEY_DESTROYED("experimentId"),
    TEAM_VERSION_WITHDRAWN("workspaceId", "versionId"),
    TEAM_REMOVED("workspaceId", "teamId"),
    TEAM_MEMBER_REMOVED("workspaceId", "teamId", "accountId"),
    /**
     * An end of team work set or cleared. {@code endScope} names what it covers: {@code WORKSPACE} is the workspace's
     * default and ceiling, and {@code TEAM_PROJECT} is one team project's end inside it, which also carries
     * {@code teamId}. A set carries {@code endsOnDay} and {@code keepUntilDay} as epoch days; a clear carries neither.
     * For each workspace and each team project, the last fact by recording time decides the end.
     */
    TEAM_WORK_END_CHANGED("workspaceId", "endScope", "cleared");

    private final String requiredReferences;

    PrivacyJournalKind(String... requiredReferences) {
        this.requiredReferences = String.join(",", requiredReferences);
    }

    public Set<String> requiredReferences() {
        return Set.of(requiredReferences.split(","));
    }
}
