package de.tum.cit.aet.hephaestus.accounts.auth.audit;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Sign-In owns the instance-only history, including its transaction boundaries and request metadata. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class AdminActionRecorder {
    private final AuthEventLogger audit;
    private final ObjectMapper json;

    public boolean record(AdminAction action) {
        return switch (action) {
            case AdminAction.NamespaceRemedied(var actor, var workspace, var erased) ->
                event(
                                AuthEvent.EventType.PERSON_DATA_NAMESPACE_REMEDIED,
                                actor,
                                fields().put("erasedConnections", erased))
                        .workspace(workspace)
                        .recordInCurrentTransaction();
            case AdminAction.InstallationAdopted(var actor, var installation, var workspace) ->
                event(
                                AuthEvent.EventType.GITHUB_INSTALLATION_ADOPTED,
                                actor,
                                fields().put("installationId", installation))
                        .account(actor)
                        .workspace(workspace)
                        .recordInCurrentTransaction();
            case AdminAction.InstallationDeclined(var actor, var installation) ->
                event(
                                AuthEvent.EventType.GITHUB_INSTALLATION_DECLINED,
                                actor,
                                fields().put("installationId", installation))
                        .account(actor)
                        .recordInCurrentTransaction();
            case AdminAction.EventReplayed(var actor, var failed) ->
                event(AuthEvent.EventType.INSTANCE_EVENT_REPLAYED, actor, fields().put("failedEventId", failed))
                        .account(actor)
                        .recordInCurrentTransaction();

            case AdminAction.ConnectionCreated(var id, var slug) ->
                current(AuthEvent.EventType.LLM_CONNECTION_CREATED, connection(id, slug))
                        .record();
            case AdminAction.ConnectionUpdated(var id, var slug) ->
                current(AuthEvent.EventType.LLM_CONNECTION_UPDATED, connection(id, slug))
                        .record();
            case AdminAction.ConnectionDeleted(var id, var slug) ->
                current(AuthEvent.EventType.LLM_CONNECTION_DELETED, connection(id, slug))
                        .record();
            case AdminAction.ModelCreated(var id, var connection, var slug) ->
                current(AuthEvent.EventType.LLM_MODEL_CREATED, model(id, connection, slug))
                        .record();
            case AdminAction.ModelUpdated(var id, var connection, var slug) ->
                current(AuthEvent.EventType.LLM_MODEL_UPDATED, model(id, connection, slug))
                        .record();
            case AdminAction.ModelDeleted(var id, var connection, var slug) ->
                current(AuthEvent.EventType.LLM_MODEL_DELETED, model(id, connection, slug))
                        .record();
            case AdminAction.ModelPriceChanged(var id, var mode) ->
                current(
                                AuthEvent.EventType.LLM_MODEL_PRICE_CHANGED,
                                fields().put("modelId", id).put("pricingMode", mode))
                        .record();
            case AdminAction.ModelPriceCompleted(var id, var price, var read, var write) ->
                current(
                                AuthEvent.EventType.LLM_MODEL_PRICE_CHANGED,
                                fields().put("modelId", id)
                                        .put("priceId", price)
                                        .put("action", "complete")
                                        .put("cacheRead", read)
                                        .put("cacheWrite", write))
                        .recordNowInCurrentTransaction();
            case AdminAction.ModelSharingChanged(var id, var visibility, var count) ->
                current(
                                AuthEvent.EventType.LLM_MODEL_SHARING_CHANGED,
                                fields().put("modelId", id)
                                        .put("visibility", visibility)
                                        .put("workspaceCount", count))
                        .record();
            case AdminAction.ModelSettingsChanged(var allowed) ->
                current(AuthEvent.EventType.LLM_SETTINGS_CHANGED, fields().put("allowWorkspaceConnections", allowed))
                        .record();
            case AdminAction.PersonalAiChanged(var local, var cloud, var monthly, var person) ->
                current(
                                AuthEvent.EventType.LLM_SETTINGS_CHANGED,
                                fields().put("personalInHouseModelId", local)
                                        .put("personalCloudModelId", cloud)
                                        .put("personalMonthlyBudgetUsd", monthly)
                                        .put("personalPersonMonthlyBudgetUsd", person))
                        .recordInCurrentTransaction();
            case AdminAction.InstallationBudgetChanged(var monthly, var unlimited) ->
                current(
                                AuthEvent.EventType.LLM_SETTINGS_CHANGED,
                                fields().put("installationMonthlyBudgetUsd", monthly)
                                        .put("installationUnlimited", unlimited))
                        .recordInCurrentTransaction();
            case AdminAction.NewWorkspaceBudgetChanged(var monthly, var unlimited) ->
                current(
                                AuthEvent.EventType.LLM_SETTINGS_CHANGED,
                                fields().put("newWorkspaceMonthlyBudgetUsd", monthly)
                                        .put("newWorkspaceBudgetUnlimited", unlimited))
                        .recordInCurrentTransaction();

            case AdminAction.DestinationsChanged(
                    var actor,
                    var published,
                    var restricted,
                    var nativeId,
                    var paused,
                    var version) ->
                event(
                                AuthEvent.EventType.PRODUCT_FEEDBACK_DESTINATIONS_CHANGED,
                                actor,
                                fields().put("publicRepository", published)
                                        .put("privateRepository", restricted)
                                        .put("privateRepositoryNativeId", nativeId)
                                        .put("paused", paused)
                                        .put("noticeVersion", version))
                        .recordInCurrentTransaction();
            case AdminAction.CleanupConfirmed(var actor, var cleanup, var step, var repository) ->
                event(
                                AuthEvent.EventType.PRODUCT_FEEDBACK_CLEANUP_CONFIRMED,
                                actor,
                                fields().put("cleanupId", cleanup.toString())
                                        .put("step", step)
                                        .put("repository", repository))
                        .recordInCurrentTransaction();
            case AdminAction.FeedbackFiled(var actor, var feedback) ->
                event(
                                AuthEvent.EventType.PRODUCT_FEEDBACK_FILED_BY_ADMIN,
                                actor,
                                fields().put("feedbackId", feedback.toString()))
                        .recordInCurrentTransaction();
            case AdminAction.DatasetReleased(var actor, var workspace, var disclosure, var schema, var minimum) ->
                event(
                                AuthEvent.EventType.RESEARCH_DATASET_RELEASED,
                                actor,
                                fields().put("disclosureId", disclosure.toString())
                                        .put("schemaVersion", schema)
                                        .put("minimumParticipants", minimum))
                        .workspace(workspace)
                        .recordInCurrentTransaction();
            case AdminAction.RemovalRecorded(var actor, var workspace, var disclosure, var closure) ->
                event(
                                AuthEvent.EventType.RESEARCH_REMOVAL_RECORDED,
                                actor,
                                fields().put("disclosureId", disclosure.toString())
                                        .put("closure", closure))
                        .workspace(workspace)
                        .recordInCurrentTransaction();
            case AdminAction.ReservedDaysChanged(var actor, var workspace, var before, var after) -> {
                var periods = fields();
                periods.set("before", before == null ? json.nullNode() : days(before));
                var kept = periods.putArray("after");
                after.forEach(period -> kept.add(days(period)));
                yield event(AuthEvent.EventType.RESEARCH_RESERVED_DAYS_CHANGED, actor, periods)
                        .workspace(workspace)
                        .recordInCurrentTransaction();
            }

            case AdminAction.SilentModeChanged(var engaged, var reason) -> {
                var details = fields().put("engaged", engaged);
                if (reason != null) details.put("reason", reason);
                yield current(AuthEvent.EventType.SILENT_MODE_CHANGED, details).record();
            }
            case AdminAction.EmergencyAccessChanged(var actor, var workspace, var grant, var started) ->
                event(
                                AuthEvent.EventType.EMERGENCY_ACCESS_CHANGED,
                                actor,
                                fields().put("grantId", grant).put("started", started))
                        .workspace(workspace)
                        .recordNowInCurrentTransaction();
            case AdminAction.EmergencyStopChanged(var engaged) ->
                current(AuthEvent.EventType.EMERGENCY_STOP_CHANGED, fields().put("engaged", engaged))
                        .record();
            case AdminAction.OperatorStatementChanged(var actor) ->
                event(AuthEvent.EventType.OPERATOR_STATEMENT_CHANGED, actor, fields())
                        .recordInCurrentTransaction();
            case AdminAction.PublicUsageChanged(var actor, var allowed) ->
                event(AuthEvent.EventType.PUBLIC_USAGE_CHANGED, actor, fields().put("allowed", allowed))
                        .recordInCurrentTransaction();
            case AdminAction.PublicAddressConfirmed(var actor, var address, var previous, var state) ->
                event(
                                AuthEvent.EventType.PUBLIC_ADDRESS_CONFIRMED,
                                actor,
                                fields().put("address", address)
                                        .put("previousAddress", previous)
                                        .put("previousState", state))
                        .recordNowInCurrentTransaction();
            case AdminAction.ProviderChangesHeld(var actor, var state) ->
                event(AuthEvent.EventType.PROVIDER_CHANGES_HELD, actor, fields().put("previousState", state))
                        .recordNowInCurrentTransaction();
            case AdminAction.RestoreHoldRaised(var actor, var held, var marked, var previous, var lifted) ->
                audit.event(AuthEvent.EventType.RESTORE_HOLD_RAISED, AuthEvent.Result.SUCCESS)
                        .actingAccount(actor)
                        .details(json.writeValueAsString(Map.of(
                                "heldSince",
                                held.toString(),
                                "marked",
                                marked,
                                "previous",
                                new PreviousHold(previous, lifted))))
                        .recordNowInCurrentTransaction();
            case AdminAction.RestoreChecksStopped(var actor, var held, var checks) ->
                event(
                                AuthEvent.EventType.RESTORE_CHECKS_STOPPED,
                                actor,
                                fields().put("heldSince", held.toString()).put("checks", checks))
                        .record();
        };
    }

    private record PreviousHold(Instant heldSince, @Nullable Instant liftedAt) {}

    private AuthEventLogger.Draft event(AuthEvent.EventType type, @Nullable Long actor, ObjectNode details) {
        return audit.event(type, AuthEvent.Result.SUCCESS).actingAccount(actor).details(details.toString());
    }

    private AuthEventLogger.Draft current(AuthEvent.EventType type, ObjectNode details) {
        return event(type, SecurityUtils.getCurrentAccountId().orElse(null), details);
    }

    private ObjectNode fields() {
        return json.createObjectNode();
    }

    private ObjectNode connection(long id, String slug) {
        return fields().put("connectionId", id).put("slug", slug);
    }

    private ObjectNode model(long id, long connection, String slug) {
        return fields().put("modelId", id).put("connectionId", connection).put("slug", slug);
    }

    private ObjectNode days(AdminAction.Days days) {
        return fields().put(
                        "firstDay",
                        days.firstDay() == null ? null : days.firstDay().toString())
                .put("lastDay", days.lastDay().toString());
    }
}
