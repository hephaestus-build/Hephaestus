package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.Set;

/** Privacy facts that recovery must reapply, and the identifiers needed to replay each fact. */
public enum PrivacyJournalKind {
    ACCOUNT_ERASED("accountId"),
    PERSON_ERASED("identities", "externalCopiesRemoved"),
    /** A person's erasure passed its Slack reply gate: each frozen reply was deleted or an administrator resolved it. */
    SLACK_REPLIES_SETTLED("identities", "replyDigests"),
    WORKSPACE_PURGED("workspaceId"),
    ORGANIZATION_ERASED("organizationId"),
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
    /** A person deleted one message of a conversation with their Mentor, or all of it up to {@code through}. */
    CONVERSATION_DELETED("workspaceId", "accountId", "through", "conversation"),
    SLACK_CHANNEL_ERASED("workspaceId", "channelId"),
    /**
     * The author edited or deleted a message in Slack. A stored message of a channel is named by {@code messageId}. A
     * message to Hephaestus is held by the session of its author, so its place in Slack names it, and {@code through} is
     * the time of the change.
     */
    SLACK_MESSAGE_CHANGED("workspaceId", "change"),
    SLACK_PARTICIPANT_WITHDRAWN("workspaceId", "slackTeamId", "scope", "decidedAt", "slackUserIds"),
    REPOSITORY_REMOVED("workspaceId"),
    RECORD_DELETED("recordId"),
    MEMBERSHIP_ENDED("accountId", "workspaceId", "endedBy"),
    ACCOUNT_SUSPENDED("accountId"),
    CONNECTION_ALERTS_CHANGED("accountId", "enabled", "decidedAt"),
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
    RESEARCH_MAPPING_ERASED("datasetId", "closure", "closedAt");

    private final String requiredReferences;

    PrivacyJournalKind(String... requiredReferences) {
        this.requiredReferences = String.join(",", requiredReferences);
    }

    public Set<String> requiredReferences() {
        return Set.of(requiredReferences.split(","));
    }
}
