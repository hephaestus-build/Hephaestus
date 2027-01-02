package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.learning.entry.dto.ChangeKeysRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.CreateLearningEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningDraftDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningVersionDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningVersionTextDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.ManagedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.PublishLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.SaveLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.SetLearningStateRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.UseLearningVersionRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** How a workspace admin writes outcomes, activities and resources, and says what helps with what. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/learning/entries")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
@ConditionalOnServerRole
public class LearningEntryController {
    private static final String STALE_DRAFT =
            "Somebody saved, published or discarded the draft. reason, updatedBy and updatedAt say what happened";

    private static final String CHANGED = "Somebody changed the entry after the admin opened it";

    private final LearningEntryService entries;
    private final LearningLinkService links;
    private final LearningReads reads;
    private final LearningPages pages;
    private final PublicApiUrls publicApiUrls;

    @GetMapping
    @Operation(operationId = "listManagedEntries", summary = "List every outcome, activity and resource in every state")
    public List<ManagedLearningEntryDTO> list(WorkspaceContext ctx) {
        return reads.managed(ctx);
    }

    @PostMapping
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "createLearningEntry", summary = "Start an entry as a draft")
    @ApiResponse(responseCode = "201", description = "The draft is saved")
    @ApiResponse(
            responseCode = "409",
            description = "The workspace has an entry with this key",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> create(
            WorkspaceContext ctx, @RequestBody @Valid CreateLearningEntryRequestDTO request) {
        entries.create(ctx, request);
        return ResponseEntity.created(publicApiUrls.uri(
                        "/workspaces/{workspaceSlug}/learning/entries/{key}/draft", ctx.slug(), request.key()))
                .build();
    }

    @RecentSignInExempt(
            reason = "nobody but the admins ever read this entry, and the request names the draft that they saw")
    @DeleteMapping("/{key}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(
            operationId = "deleteLearningEntry",
            summary = "Delete an entry that nobody published",
            description = "Nothing brings it back. A published entry stays: archive it.")
    @ApiResponse(responseCode = "204", description = "The entry is deleted")
    @ApiResponse(
            responseCode = "409",
            description = "The entry is published. Or: " + CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> delete(
            WorkspaceContext ctx,
            @PathVariable String key,
            @Parameter(description = "The draft as the admin saw it") @RequestParam int expectedRevision) {
        entries.delete(ctx, key, expectedRevision);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{key}/state")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "setLearningEntryState", summary = "Archive an entry or bring it back")
    @ApiResponse(responseCode = "204", description = "The entry has the state")
    public ResponseEntity<Void> state(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid SetLearningStateRequestDTO request) {
        entries.setState(ctx, key, request.state());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{key}/helped-by")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "setLearningHelpedBy", summary = "Say what helps with an entry, in order")
    @ApiResponse(responseCode = "204", description = "These entries help with it")
    @ApiResponse(
            responseCode = "409",
            description = "from is not true any more",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> helpedBy(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid ChangeKeysRequestDTO request) {
        links.setHelpedBy(ctx, key, request.from(), request.to());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{key}/helps-with")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "setLearningHelpsWith", summary = "Say what an entry helps with")
    @ApiResponse(responseCode = "204", description = "It helps with these entries")
    @ApiResponse(
            responseCode = "409",
            description = "from is not true any more",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> helpsWith(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid ChangeKeysRequestDTO request) {
        links.setHelpsWith(ctx, key, request.from(), request.to());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{key}/draft")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(operationId = "getLearningDraft", summary = "Read the draft of an entry")
    public LearningDraftDTO draft(WorkspaceContext ctx, @PathVariable String key) {
        return entries.draft(ctx, key);
    }

    @PutMapping("/{key}/draft")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @AuditExempt(reason = "The draft says who saved it, and people read its words only after a publication")
    @Operation(operationId = "saveLearningDraft", summary = "Save the draft of an entry, or start one")
    @ApiResponse(responseCode = "200", description = "The saved draft")
    @ApiResponse(
            responseCode = "409",
            description = STALE_DRAFT,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public LearningDraftDTO saveDraft(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid SaveLearningDraftRequestDTO request) {
        return entries.saveDraft(ctx, key, request);
    }

    @RecentSignInExempt(reason = "nobody but the admins read a draft, and the words in use stay")
    @DeleteMapping("/{key}/draft")
    @AuditExempt(reason = "People never read a draft, and the words in use stay")
    @Operation(operationId = "discardLearningDraft", summary = "Throw the draft of a published entry away")
    @ApiResponse(responseCode = "204", description = "The entry has no draft")
    @ApiResponse(
            responseCode = "409",
            description = STALE_DRAFT,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> discardDraft(
            WorkspaceContext ctx, @PathVariable String key, @RequestParam int expectedRevision) {
        entries.discardDraft(ctx, key, expectedRevision);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{key}/draft/publish")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(
            operationId = "publishLearningDraft",
            summary = "Publish the draft",
            description = "People read its words from now on. A new entry comes into use. The earlier version stays.")
    @ApiResponse(responseCode = "200", description = "The entry as people read it")
    @ApiResponse(
            responseCode = "409",
            description = STALE_DRAFT,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public LearningEntryDTO publish(
            WorkspaceContext ctx,
            @PathVariable String key,
            @RequestBody @Valid PublishLearningDraftRequestDTO request) {
        entries.publish(ctx, key, request.expectedRevision());
        return pages.entry(ctx, key);
    }

    @GetMapping("/{key}/versions")
    @Operation(operationId = "listLearningVersions", summary = "List the published versions, newest first")
    public List<LearningVersionDTO> versions(WorkspaceContext ctx, @PathVariable String key) {
        return entries.versions(ctx, key);
    }

    @GetMapping("/{key}/versions/{number}")
    @RateLimited(RateLimit.WORK_READ)
    @Operation(operationId = "getLearningVersion", summary = "Read the words of a published version")
    public LearningVersionTextDTO version(WorkspaceContext ctx, @PathVariable String key, @PathVariable int number) {
        return entries.version(ctx, key, number);
    }

    @PostMapping("/{key}/versions/{number}/use")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "useLearningVersion", summary = "Put an older or a newer version in use")
    @ApiResponse(responseCode = "200", description = "The entry as people read it")
    @ApiResponse(
            responseCode = "409",
            description = CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public LearningEntryDTO use(
            WorkspaceContext ctx,
            @PathVariable String key,
            @PathVariable int number,
            @RequestBody @Valid UseLearningVersionRequestDTO request) {
        entries.use(ctx, key, number, request.currentVersion());
        return pages.entry(ctx, key);
    }
}
