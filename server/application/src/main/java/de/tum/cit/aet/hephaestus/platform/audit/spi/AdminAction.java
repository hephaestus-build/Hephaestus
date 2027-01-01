package de.tum.cit.aet.hephaestus.platform.audit.spi;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Only the fields for the audit log cross this boundary. Never pass a request, a credential or report text. */
public sealed interface AdminAction {
    record NamespaceRemedied(long actor, long workspaceId, int erasedConnections) implements AdminAction {}

    record ConnectionCreated(long connectionId, String slug) implements AdminAction {}

    record ConnectionUpdated(long connectionId, String slug) implements AdminAction {}

    record ConnectionDeleted(long connectionId, String slug) implements AdminAction {}

    record ModelCreated(long modelId, long connectionId, String slug) implements AdminAction {}

    record ModelUpdated(long modelId, long connectionId, String slug) implements AdminAction {}

    record ModelDeleted(long modelId, long connectionId, String slug) implements AdminAction {}

    record ModelPriceChanged(long modelId, String pricingMode) implements AdminAction {}

    record ModelPriceCompleted(long modelId, long priceId, boolean cacheRead, boolean cacheWrite)
            implements AdminAction {}

    record ModelSharingChanged(long modelId, String visibility, int workspaceCount) implements AdminAction {}

    record ModelSettingsChanged(boolean allowWorkspaceConnections) implements AdminAction {}

    record PersonalAiChanged(
            @Nullable Long inHouseModelId,
            @Nullable Long cloudModelId,
            @Nullable BigDecimal monthlyBudgetUsd,
            @Nullable BigDecimal personMonthlyBudgetUsd)
            implements AdminAction {}

    record InstallationBudgetChanged(@Nullable BigDecimal monthlyBudgetUsd, boolean unlimited) implements AdminAction {}

    record OrganizationBudgetChanged(@Nullable BigDecimal monthlyBudgetUsd) implements AdminAction {}

    record NewWorkspaceBudgetChanged(@Nullable BigDecimal monthlyBudgetUsd, boolean unlimited) implements AdminAction {}

    record DestinationsChanged(
            long actor,
            @Nullable String publicRepository,
            @Nullable String privateRepository,
            @Nullable Long privateRepositoryNativeId,
            boolean paused,
            int noticeVersion)
            implements AdminAction {}

    record CleanupConfirmed(long actor, UUID cleanupId, String step, String repository) implements AdminAction {}

    record FeedbackFiled(long actor, UUID feedbackId) implements AdminAction {}

    /** Only the minimum that the release met may appear here. No participant count or identifier. */
    record DatasetReleased(long actor, long workspaceId, UUID disclosureId, int schemaVersion, int minimumParticipants)
            implements AdminAction {}

    record RemovalRecorded(
            long actor,
            long workspaceId,
            UUID disclosureId,
            @Nullable String closure) implements AdminAction {
        public RemovalRecorded {
            if (closure != null && !closure.equals("DESTROYED") && !closure.equals("ANONYMIZED")) {
                throw new IllegalArgumentException("Unknown closure");
            }
        }
    }
    /** UTC days, the last one included. No first day means every day through the last. */
    record Days(@Nullable LocalDate firstDay, LocalDate lastDay) {}

    record ReservedDaysChanged(
            long actor, long workspaceId, @Nullable Days before, List<Days> after) implements AdminAction {
        public ReservedDaysChanged {
            after = List.copyOf(after);
        }
    }

    record SilentModeChanged(boolean engaged, @Nullable String reason) implements AdminAction {}

    record EmergencyAccessChanged(long actor, long workspaceId, long grantId, boolean started) implements AdminAction {}

    record EmergencyStopChanged(boolean engaged) implements AdminAction {}

    record OperatorStatementChanged(long actor) implements AdminAction {}

    /** @param allowed {@code null} when the organization returns to the setting of the installation */
    record PublicUsageChanged(long actor, @Nullable Boolean allowed) implements AdminAction {}

    record PublicAddressConfirmed(
            long actor, String address, @Nullable String previousAddress, String previousState)
            implements AdminAction {}

    record ProviderChangesHeld(long actor, String previousState) implements AdminAction {}

    record RestoreHoldRaised(
            long actor,
            Instant heldSince,
            int marked,
            Instant previousHeldSince,
            @Nullable Instant previousLiftedAt) implements AdminAction {}

    record RestoreHoldConfirmed(long actor, Instant heldSince) implements AdminAction {}

    record RestoreChecksStopped(long actor, Instant heldSince, int checks) implements AdminAction {}
}
