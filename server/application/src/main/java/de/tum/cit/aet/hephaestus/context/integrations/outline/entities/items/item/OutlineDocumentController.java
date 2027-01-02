package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineInsightsDTO.OutlineDocumentRowDTO;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.context.queries.WorkItemPageDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/outline")
@RequiredArgsConstructor
public class OutlineDocumentController {
    private final AdmittedWorkService work;
    private final Optional<OutlineWorkReader> documents;
    private final Optional<History> history;
    private final OutlineInsights insights;

    interface History {
        Optional<OutlineComparisonDTO> compare(long workspaceId, long reader, long itemId, UUID from, UUID to);
    }

    @Schema(name = "OutlineDocumentPage")
    public record OutlineDocumentPageDTO(
            @NonNull WorkItemPageDTO work, @NonNull OutlineDocumentDTO document) {}

    public record OutlineComparisonDTO(
            @NonNull String before, @NonNull String after) {
        @Override
        public String toString() {
            return "OutlineComparisonDTO[redacted]";
        }
    }

    @GetMapping("/documents")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listOutlineDocuments",
            summary = "List the Outline documents that you may open, last edited first")
    public CursorPageDTO<OutlineDocumentRowDTO> listOutlineDocuments(
            WorkspaceContext workspace,
            @ParameterObject OutlineInsights.Filter filter,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        OutlineInsights.Filter.check(parameters, Set.of("cursor", "size"));
        return insights.documents(workspace.id(), CurrentAccount.requireId(), filter, cursor, size);
    }

    @GetMapping("/collections")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listOutlineReadableCollections",
            summary = "List the Outline collections with a document that you may open, by name")
    public List<OutlineCollectionRowDTO> listOutlineReadableCollections(WorkspaceContext workspace) {
        return insights.collections(workspace.id(), CurrentAccount.requireId());
    }

    @GetMapping("/insights")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getOutlineInsights",
            summary =
                    "Count the Outline documents that you may open by collection and day, with the same filter as the list")
    public OutlineInsightsDTO getOutlineInsights(
            WorkspaceContext workspace,
            @ParameterObject OutlineInsights.Filter filter,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        OutlineInsights.Filter.check(parameters, Set.of());
        return insights.summary(workspace.id(), CurrentAccount.requireId(), filter);
    }

    @GetMapping("/documents/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getOutlineDocument",
            summary = "Read one Outline document with its comments, revisions and related work")
    public ResponseEntity<OutlineDocumentPageDTO> getOutlineDocument(
            WorkspaceContext workspace, @PathVariable String itemId) {
        var opened = work.open(
                workspace.id(),
                PersonAct.fromPrincipal(),
                itemId,
                IntegrationKind.OUTLINE,
                DocumentEvents.DOCUMENT,
                root -> documents.flatMap(
                        reader -> reader.document(root.item(), root.accountId(), root.reference(), root.revision())));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new OutlineDocumentPageDTO(opened.work(), opened.content()));
    }

    @GetMapping("/documents/{itemId}/comparison")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getOutlineComparison",
            summary = "Compare two readable revisions of the same Outline document",
            description = "Answers 502 if Outline did not answer. Answers 503 if Outline limits requests; Retry-After"
                    + " says how many seconds to wait.")
    public ResponseEntity<OutlineComparisonDTO> getOutlineComparison(
            WorkspaceContext workspace, @PathVariable String itemId, @RequestParam UUID from, @RequestParam UUID to) {
        if (from.equals(to)) throw new EntityNotFoundException("Item", itemId);
        var opened = work.open(
                workspace.id(),
                PersonAct.fromPrincipal(),
                itemId,
                IntegrationKind.OUTLINE,
                DocumentEvents.DOCUMENT,
                root -> history.flatMap(revisions -> revisions.compare(
                        workspace.id(), root.accountId(), root.item().itemId(), from, to)));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(opened.content());
    }
}
