package de.tum.cit.aet.hephaestus.accounts.auth.export;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AccountAuditExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAiChoiceExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountCapturedWorkExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountFeedbackExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMentoringPlanExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalContextExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPrivateReviewExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountTeamMessageExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.NotificationPreferencesExportQuery;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The structured GDPR Art. 20 export document. Serialized to JSON as the {@link AccountExport}
 * payload. Top-level {@code generatedAt} + {@code schemaVersion} bracket the contents so the format
 * can evolve.
 *
 * <p>This type is the explicit contract for what we disclose. It deliberately has NO field for
 * tokens, credential blobs, signing keys, password-equivalents, or other users' data — the absence
 * is the control. Adding such a field here is the only place it could leak, so this record is the
 * review chokepoint.
 */
public record ExportBundle(
        String schemaVersion,
        Instant generatedAt,
        Profile account,
        List<Identity> identities,
        List<Membership> workspaceMemberships,
        List<String> featureFlags,
        @Nullable Preferences preferences,
        List<AccountAuditExport.Entry> authEvents,
        AccountAiChoiceExport.@Nullable Choice aiChoice,
        NotificationPreferencesExportQuery.@Nullable Preferences notificationPreferences,
        List<Passkey> passkeys,
        List<AccountConversationExport.Message> conversationMessages,
        List<AccountTeamMessageExport.Message> teamMessages,
        List<AccountFeedbackExport.Received> feedbackReceived,
        List<AccountFeedbackExport.Response> feedbackResponses,
        @Nullable String personalGoal,
        @Nullable String personalGoalWorkspace,
        List<AccountPersonalContextExport.Grant> slackPersonalContext,
        List<AccountCapturedWorkExport.Version> capturedWork,
        List<AccountPrivateReviewExport.Observation> privateReviewObservations,
        List<AccountMentoringPlanExport.Milestone> mentoringPlanMilestones) {
    /** Current export schema version: the major part changes on a breaking shape change, the minor on a new field. */
    public static final String SCHEMA_VERSION = "2.7";

    /** The sources that another person's erasure can remove, which the worker reads under the owner's export fence. */
    record ErasableSources(
            List<AccountConversationExport.Message> conversationMessages,
            List<AccountTeamMessageExport.Message> teamMessages,
            List<AccountFeedbackExport.Received> feedbackReceived,
            List<AccountFeedbackExport.Response> feedbackResponses,
            AccountPersonalGoalExport.@Nullable Goal personalGoal,
            List<AccountPersonalContextExport.Grant> slackPersonalContext,
            List<AccountCapturedWorkExport.Version> capturedWork,
            List<AccountPrivateReviewExport.Observation> privateReviewObservations,
            List<AccountMentoringPlanExport.Milestone> mentoringPlanMilestones) {}

    ExportBundle withErasableSources(ErasableSources read) {
        return new ExportBundle(
                schemaVersion,
                generatedAt,
                account,
                identities,
                workspaceMemberships,
                featureFlags,
                preferences,
                authEvents,
                aiChoice,
                notificationPreferences,
                passkeys,
                read.conversationMessages(),
                read.teamMessages(),
                read.feedbackReceived(),
                read.feedbackResponses(),
                read.personalGoal() == null ? null : read.personalGoal().words(),
                read.personalGoal() == null ? null : read.personalGoal().workspaceSlug(),
                read.slackPersonalContext(),
                read.capturedWork(),
                read.privateReviewObservations(),
                read.mentoringPlanMilestones());
    }

    public record Passkey(
            String label,
            @Nullable Instant createdAt,
            @Nullable Instant lastUsedAt) {}

    public record Profile(
            String id,
            String displayName,
            @Nullable String primaryEmail,
            @Nullable String timeZone,
            // appRole intentionally omitted: it is controller-assigned authorization state, NOT
            // data the
            // subject "provided" under GDPR Art. 20(1) — out of portability scope. (Admin views
            // surface it
            // elsewhere.) `status` is kept: it is the subject's own account-lifecycle state.
            String status,
            Instant createdAt,
            boolean passkeyProtectionEnabled) {}

    public record Identity(
            String provider,
            String subject,
            @Nullable String login,
            @Nullable String displayName,
            // What an OpenID Connect provider's identifier claim said at the last sign-in.
            @Nullable String identifier,
            Instant linkedAt,
            @Nullable Instant lastLoginAt) {}

    public record Membership(
            @Nullable String slug,
            @Nullable String name,
            @Nullable String role) {}

    public record Preferences(
            boolean participateInResearch, boolean practiceFeedbackDeliveryEnabled, boolean publicActivityVisible) {}
}
