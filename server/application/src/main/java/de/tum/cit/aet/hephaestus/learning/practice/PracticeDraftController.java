package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.learning.practice.dto.ChangePracticeStateRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeDraftDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeProposalDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PublishPracticeVersionsRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PublishedPracticeVersionDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.SavePracticeDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.version.PracticePublication;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

/** Draft practices and versions to try: workspace admins only (ADR 0118 decisions 7 and 10). */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-drafts")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class PracticeDraftController {
    private static final String STALE =
            "Somebody changed a practice after it was read. conflicts names each one, and nothing was written";
    private static final String PUBLISH_400 = "A changed check needs expectation and reason. errors names the missing"
            + " field, and practiceSlug the practice";
    private static final String PUBLISH_422 =
            "A version cannot be published this way. label.code names the reason, and" + " practiceSlug the practice";

    private final PracticeDraftService drafts;
    private final PracticeChanges changes;
    private final PracticeRemoval removal;

    @GetMapping("/proposals")
    @Operation(operationId = "listPracticeProposals", summary = "Review draft practices and proposed definitions")
    public List<PracticeProposalDTO> proposals(WorkspaceContext ctx) {
        return drafts.proposals(ctx);
    }

    @RecentSignInExempt(reason = "the version and its trials stay, and saving the same definition brings it back")
    @DeleteMapping("/proposals/{versionId}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "dismissPracticeProposal",
            summary = "Dismiss a proposal for a practice in use",
            description = "The proposal leaves the list for every admin. Its version and its trials stay. Saving the"
                    + " same definition again brings it back.")
    @ApiResponse(responseCode = "204", description = "The proposal is not in the list")
    public ResponseEntity<Void> dismissProposal(
            WorkspaceContext ctx,
            @Parameter(schema = @Schema(type = "string", pattern = "^[1-9][0-9]*$", maxLength = 19)) @PathVariable
                    long versionId) {
        drafts.dismissProposal(ctx, versionId);
        return ResponseEntity.noContent().build();
    }

    @RateLimited(RateLimit.START_WORK)
    @PutMapping("/{practiceSlug}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "savePracticeDraft",
            summary = "Save a draft of a practice",
            description = "Takes the files of a practice folder, or an edit of a version. A slug that the workspace"
                    + " lacks becomes a draft practice. A draft practice gets the draft as its next version. A practice"
                    + " in use keeps its current version, and the draft becomes a version beside it. Practices in"
                    + " shared get a draft with the same workflow package. Either all drafts are saved, or none."
                    + " Nobody is reviewed, and no model is called. The answer has this practice first, then the"
                    + " shared ones in the order of the request.")
    @ApiResponse(responseCode = "200", description = "The saved draft of each practice")
    @ApiResponse(
            responseCode = "400",
            description = "The request is not valid, or expectedVersionId is missing for a practice that exists",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Somebody changed a practice after it was read. conflicts names each one",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "413",
            description = "The practice is too large. sizeBytes, limitBytes and largestFiles say by how much",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = "The folder is not a valid practice. problems names each file to correct",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public List<PracticeDraftDTO> save(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid SavePracticeDraftRequestDTO request) {
        return drafts.save(ctx, practiceSlug, request);
    }

    @PostMapping("/{practiceSlug}/publish")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "publishPracticeVersions",
            summary = "Publish versions",
            description =
                    "Publishes versions. The practices still use their current versions. If a check changed and no"
                            + " test answered it, confirmNotTested is needed, and the version keeps the state Not tested. Either"
                            + " all versions are published, or none. A version that is published already does not change: the"
                            + " answer gives its stored test state and expectation.")
    @ApiResponse(responseCode = "200", description = "The published versions in the order of the request")
    @ApiResponse(
            responseCode = "400",
            description = PUBLISH_400,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = STALE,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = PUBLISH_422,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public List<PublishedPracticeVersionDTO> publish(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid PublishPracticeVersionsRequestDTO request) {
        return published(changes.publish(
                ctx,
                answered(ctx, practiceSlug, request),
                request.confirmNotTested(),
                PracticePublication.Channel.WEB));
    }

    private List<PracticeChanges.Answered> answered(
            WorkspaceContext ctx, String practiceSlug, PublishPracticeVersionsRequestDTO request) {
        drafts.requirePractice(ctx, practiceSlug);
        return request.targets().stream()
                .map(target -> new PracticeChanges.Answered(
                        new PracticeChanges.Target(
                                target.practiceSlug(),
                                Long.parseLong(target.expectedVersionId()),
                                Long.parseLong(target.versionId())),
                        target.expectation(),
                        target.reason()))
                .toList();
    }

    private static List<PublishedPracticeVersionDTO> published(List<PracticeChanges.Published> versions) {
        return versions.stream()
                .map(published -> new PublishedPracticeVersionDTO(
                        published.practice().getSlug(),
                        String.valueOf(published.version().getId()),
                        published.version().getNumber(),
                        published.testState(),
                        published.expectation()))
                .toList();
    }

    @PatchMapping("/{practiceSlug}/state")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(
            operationId = "activatePracticeDraft",
            summary = "Put a draft practice in use",
            description = "The practice starts in feedback mode Off.")
    @ApiResponse(responseCode = "204", description = "The practice is in use")
    public ResponseEntity<Void> activate(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid ChangePracticeStateRequestDTO request) {
        if (request.state() != PracticeState.ACTIVE)
            throw new InvalidInputException("A draft practice can only be put in use.");
        drafts.activate(ctx, practiceSlug, request.expectedVersionId());
        return ResponseEntity.noContent().build();
    }

    @RecentSignInExempt(reason = "a draft practice has no check, so deleting it loses no history")
    @DeleteMapping("/{practiceSlug}")
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_DEFINITION")
    @Operation(operationId = "deletePracticeDraft", summary = "Delete a draft practice and its trials")
    @ApiResponse(responseCode = "204", description = "The draft practice is deleted")
    public ResponseEntity<Void> delete(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestHeader(name = "If-Match", required = false) @Nullable String ifMatch) {
        removal.deleteDraft(ctx, practiceSlug, ifMatch == null ? null : EntityTagPrecondition.parse(ifMatch));
        return ResponseEntity.noContent().build();
    }
}
