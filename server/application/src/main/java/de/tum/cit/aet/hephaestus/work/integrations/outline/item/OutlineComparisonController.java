package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/outline")
@RequiredArgsConstructor
public class OutlineComparisonController {
    private final Optional<History> history;

    interface History {
        Optional<OutlineComparisonDTO> compare(long workspaceId, long reader, long itemId, UUID from, UUID to);
    }

    public record OutlineComparisonDTO(
            @NonNull String before, @NonNull String after) {
        @Override
        public String toString() {
            return "OutlineComparisonDTO[redacted]";
        }
    }

    @GetMapping("/{itemId}/comparison")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getOutlineComparison",
            summary = "Compare two readable revisions of the same Outline document")
    public ResponseEntity<OutlineComparisonDTO> getOutlineComparison(
            WorkspaceContext workspace, @PathVariable String itemId, @RequestParam UUID from, @RequestParam UUID to) {
        long reader = PersonAct.fromPrincipal().requireSelf();
        long item;
        try {
            item = Long.parseLong(itemId);
        } catch (NumberFormatException invalid) {
            var missing = new EntityNotFoundException("Item", itemId);
            missing.initCause(invalid);
            throw missing;
        }
        if (item <= 0 || !Long.toString(item).equals(itemId) || from.equals(to))
            throw new EntityNotFoundException("Item", itemId);
        var comparison = history.flatMap(service -> service.compare(workspace.id(), reader, item, from, to))
                .orElseThrow(() -> new EntityNotFoundException("Item", itemId));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(comparison);
    }
}
