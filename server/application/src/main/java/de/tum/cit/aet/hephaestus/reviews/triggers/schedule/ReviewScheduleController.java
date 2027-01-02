package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto.ReviewScheduleDTO;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto.ReviewScheduleInputDTO;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.dto.SetReviewScheduleEnabledRequestDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices/review-schedules")
@RequireAtLeastWorkspaceAdmin
@RequiredArgsConstructor
public class ReviewScheduleController {
    private final ReviewScheduleService schedules;

    @GetMapping
    @Operation(operationId = "listReviewSchedules", summary = "List review schedules")
    public List<ReviewScheduleDTO> list(WorkspaceContext ws) {
        return schedules.list(ws);
    }

    @RateLimited(RateLimit.START_WORK)
    @PostMapping
    @Operation(operationId = "createReviewSchedule", summary = "Create a review schedule")
    @ApiResponse(responseCode = "201", description = "Created")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REVIEW_SCHEDULE")
    public ResponseEntity<ReviewScheduleDTO> create(
            WorkspaceContext ws, @Valid @RequestBody ReviewScheduleInputDTO input) {
        return ResponseEntity.status(201).body(schedules.create(ws, input));
    }

    @RateLimited(RateLimit.START_WORK)
    @PutMapping("/{scheduleId}")
    @Operation(operationId = "updateReviewSchedule", summary = "Update a review schedule")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REVIEW_SCHEDULE")
    public ReviewScheduleDTO replace(
            WorkspaceContext ws,
            @PathVariable UUID scheduleId,
            @Valid @RequestBody ReviewScheduleInputDTO input,
            @RequestHeader(value = "If-Match", required = false) @Nullable String etag) {
        return schedules.replace(ws, scheduleId, input, precondition(etag));
    }

    @RateLimitExempt(reason = "a stop must always work, and enabling a schedule never brings its next run forward")
    @PatchMapping("/{scheduleId}")
    @Operation(operationId = "setReviewScheduleEnabled", summary = "Enable or disable a review schedule")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REVIEW_SCHEDULE")
    public ReviewScheduleDTO enabled(
            WorkspaceContext ws,
            @PathVariable UUID scheduleId,
            @Valid @RequestBody SetReviewScheduleEnabledRequestDTO input,
            @RequestHeader(value = "If-Match", required = false) @Nullable String etag) {
        return schedules.enabled(ws, scheduleId, input.enabled(), precondition(etag));
    }

    @RecentSignInExempt(reason = "a workspace admin can schedule the review again")
    @DeleteMapping("/{scheduleId}")
    @Operation(operationId = "deleteReviewSchedule", summary = "Delete an unused review schedule")
    @ApiResponse(responseCode = "204", description = "Deleted")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REVIEW_SCHEDULE")
    public ResponseEntity<Void> delete(
            WorkspaceContext ws,
            @PathVariable UUID scheduleId,
            @RequestHeader(value = "If-Match", required = false) @Nullable String etag) {
        schedules.delete(ws, scheduleId, precondition(etag));
        return ResponseEntity.noContent().build();
    }

    private static @Nullable EntityTagPrecondition precondition(@Nullable String value) {
        return value == null ? null : EntityTagPrecondition.parse(value);
    }
}
