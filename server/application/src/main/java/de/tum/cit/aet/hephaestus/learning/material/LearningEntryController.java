package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.learning.material.dto.ChangeKeysRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.CreateLearningEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningDraftDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningVersionDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningVersionTextDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.ManagedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.PublishLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.SaveLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.SetLearningStateRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.UseLearningVersionRequestDTO;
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
import org.jspecify.annotations.Nullable;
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

/** How a workspace admin writes competencies and their material. */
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
    private final LearningReads reads;
    private final PublicApiUrls publicApiUrls;

    @GetMapping
    @Operation(operationId = "listManagedEntries", summary = "List every competency and material in every state")
    public List<ManagedLearningEntryDTO> list(WorkspaceContext ctx) {
        return reads.managed(ctx);
    }

    @PostMapping
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "createLearningEntry", summary = "Start a competency or a material as a draft")
    @ApiResponse(responseCode = "201", description = "The draft is saved")
    @ApiResponse(
            responseCode = "409",
            description = "The workspace has an entry with this key",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> create(
            WorkspaceContext ctx, @RequestBody @Valid CreateLearningEntryRequestDTO request) {
        entries.create(ctx, request);
        return ResponseEntity.created(publicApiUrls.uri(
                        "/workspaces/{workspaceSlug}/learning/entries/{key}", ctx.slug(), request.key()))
                .build();
    }

    @RecentSignInExempt(
            reason = "no Check or Finding loses its text, and the request names what the admin saw."
                    + " Members keep a goal that names the competency, with the name that they chose")
    @DeleteMapping("/{key}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(
            operationId = "deleteLearningEntry",
            summary = "Delete an entry that nothing names",
            description =
                    "Nothing brings it back. Members keep their goals for this competency, with the name that they chose.")
    @ApiResponse(responseCode = "204", description = "The entry is deleted")
    @ApiResponse(
            responseCode = "409",
            description = "A criterion, a Check or a Finding names the entry. Or: " + CHANGED,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> delete(
            WorkspaceContext ctx,
            @PathVariable String key,
            @Parameter(description = "The version that was in use. Leave it out if nobody published the entry")
                    @RequestParam(required = false)
                    @Nullable
                    Integer currentVersion,
            @Parameter(description = "The revision of the draft. Leave it out if there was none")
                    @RequestParam(required = false)
                    @Nullable
                    Integer draftRevision) {
        entries.delete(ctx, key, currentVersion, draftRevision);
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

    @PutMapping("/{key}/competencies")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
    @Operation(operationId = "setMaterialCompetencies", summary = "Say which competencies a material explains")
    @ApiResponse(responseCode = "204", description = "The material explains these competencies")
    @ApiResponse(
            responseCode = "409",
            description = "from is not true any more",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> competencies(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid ChangeKeysRequestDTO request) {
        entries.setCompetencies(ctx, key, request.from(), request.to());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{key}/draft")
    @Operation(operationId = "getLearningDraft", summary = "Read the draft of an entry")
    public LearningDraftDTO draft(WorkspaceContext ctx, @PathVariable String key) {
        return entries.draft(ctx, key);
    }

    @PutMapping("/{key}/draft")
    @AuditExempt(reason = "The draft says who saved it, and people read its words only after a publication")
    @Operation(operationId = "saveLearningDraft", summary = "Save the draft of an entry, or start one")
    @ApiResponse(responseCode = "200", description = "The saved draft")
    @ApiResponse(
            responseCode = "409",
            description = STALE_DRAFT,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public LearningDraftDTO saveDraft(
            WorkspaceContext ctx, @PathVariable String key, @RequestBody @Valid SaveLearningDraftRequestDTO request) {
        return entries.saveDraft(ctx, key, request.expectedRevision(), request.currentVersion(), request.content());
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
            WorkspaceContext ctx, @PathVariable String key, @RequestParam int revision) {
        entries.discardDraft(ctx, key, revision);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{key}/draft/publish")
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
        return reads.entry(ctx, key);
    }

    @GetMapping("/{key}/versions")
    @Operation(operationId = "listLearningVersions", summary = "List the published versions, newest first")
    public List<LearningVersionDTO> versions(WorkspaceContext ctx, @PathVariable String key) {
        return entries.versions(ctx, key);
    }

    @GetMapping("/{key}/versions/{number}")
    @Operation(operationId = "getLearningVersion", summary = "Read the words of a published version")
    public LearningVersionTextDTO version(WorkspaceContext ctx, @PathVariable String key, @PathVariable int number) {
        return entries.version(ctx, key, number);
    }

    @PostMapping("/{key}/versions/{number}/use")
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
        return reads.entry(ctx, key);
    }
}
