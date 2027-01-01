package de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.accounts.sessions.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.WorkItemPageDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** The addresses that each tool with work has, in its own words. As a test component, only a test that asks for it has them. */
@TestComponent
@ConditionalOnServerRole
@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/quillroom")
public class QuillroomController {
    private final AdmittedWorkService work;
    private final QuillroomPages pages;

    public QuillroomController(AdmittedWorkService work, QuillroomPages pages) {
        this.work = work;
        this.pages = pages;
    }

    public record QuillroomRowDTO(String id, Visible reference, String shelfId) {}

    public record QuillroomPageDTO(WorkItemPageDTO work, String text) {}

    public record QuillroomShelfDTO(String id, String name, String state, Instant updatedAt, boolean complete) {}

    public record QuillroomShelfCountDTO(String shelfId, WorkCountDTO documents) {}

    public record QuillroomInsightsDTO(WorkCountDTO documents, List<QuillroomShelfCountDTO> shelves) {}

    @GetMapping("/documents")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    public CursorPageDTO<QuillroomRowDTO> documents(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable List<String> shelf,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam Map<String, String> parameters) {
        check(parameters, Set.of("shelf", "cursor", "size"));
        return pages.list(workspace.id(), CurrentAccount.requireId(), shelf, cursor, size);
    }

    @GetMapping("/shelves")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    public List<QuillroomShelfDTO> shelves(WorkspaceContext workspace) {
        return pages.shelves(workspace.id(), CurrentAccount.requireId());
    }

    @GetMapping("/insights")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    public QuillroomInsightsDTO insights(
            WorkspaceContext workspace,
            @RequestParam(required = false) @Nullable List<String> shelf,
            @RequestParam Map<String, String> parameters) {
        check(parameters, Set.of("shelf"));
        return pages.insights(workspace.id(), CurrentAccount.requireId(), shelf);
    }

    @GetMapping("/documents/{itemId}")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    public ResponseEntity<QuillroomPageDTO> document(WorkspaceContext workspace, @PathVariable String itemId) {
        var opened = work.open(
                workspace.id(),
                PersonAct.fromPrincipal(),
                itemId,
                QuillroomWork.KIND,
                QuillroomWork.DOCUMENT,
                root -> pages.body(workspace.id(), root.accountId(), root.item().itemId()));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new QuillroomPageDTO(opened.work(), opened.content()));
    }

    private static void check(Map<String, String> parameters, Set<String> known) {
        if (!known.containsAll(parameters.keySet())) throw new InvalidInputException("There is no such filter.");
    }
}
