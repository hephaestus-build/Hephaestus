package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.dto.GroupRefDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.MemberPracticeDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.spi.DeliveredPracticeFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-pages")
@RequiredArgsConstructor
@ConditionalOnServerRole
@Tag(name = "practice-catalog")
public class PracticePagesController {
    private final PracticeService practices;
    private final PracticeVersionService versions;
    private final WorkspaceReviewDefaultsProvider defaults;
    private final CatalogOriginPresenter presenter;
    private final ObjectProvider<DeliveredPracticeFeedback> delivered;
    private final PracticeFileService files;

    @GetMapping
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "listMemberPractices")
    public List<MemberPracticeDTO> list(WorkspaceContext ctx) {
        var mode = defaults.rawDefaultFeedbackMode(ctx.id());
        return practices.listMemberPractices(ctx).stream()
                .map(practice -> summary(practice, versions.definitionOf(practice.getCurrentVersion()), mode))
                .toList();
    }

    @GetMapping("/admin")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "listAdminPracticePages")
    public List<PracticeDTO> adminList(WorkspaceContext ctx) {
        return presenter.presentPractices(ctx.id(), practices.listPracticePagesForAdmin(ctx));
    }

    @GetMapping("/{practiceId}")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(operationId = "getMemberPracticePage")
    public MemberPracticeDTO.Page page(WorkspaceContext ctx, @PathVariable String practiceId) {
        var practice = practices.getMemberPractice(ctx, practiceId(practiceId));
        var mode = defaults.rawDefaultFeedbackMode(ctx.id());
        if ((practice.isStopped() || FeedbackModeResolver.effectiveModeOf(practice, mode) == FeedbackMode.OFF)
                && !delivered.getObject().canRead(ctx.id(), practice.getId())) {
            throw new EntityNotFoundException("Practice", practiceId);
        }
        var definition = versions.definitionOf(practice.getCurrentVersion());
        var summary = summary(practice, definition, mode);
        return new MemberPracticeDTO.Page(summary, definition.guidance());
    }

    @GetMapping("/{practiceId}/admin")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getAdminPracticePage")
    public PracticeDTO admin(WorkspaceContext ctx, @PathVariable String practiceId) {
        return presenter.present(ctx.id(), practices.getPracticeForAdmin(ctx, practiceId(practiceId)));
    }

    @GetMapping("/{practiceId}/files")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getPracticePageFiles")
    public Map<String, String> files(WorkspaceContext ctx, @PathVariable String practiceId) {
        return files.export(ctx, practiceId(practiceId));
    }

    private static long practiceId(String value) {
        try {
            long id = Long.parseLong(value);
            if (id > 0 && value.equals(Long.toString(id))) return id;
        } catch (NumberFormatException ignored) {
            // Report malformed and out-of-range values in the same form.
        }
        throw new InvalidInputException("Use a positive identifier.");
    }

    private static MemberPracticeDTO summary(
            Practice practice, PracticeDefinition definition, @Nullable FeedbackMode workspaceMode) {
        var group = practice.getGroup();
        return new MemberPracticeDTO(
                practice.getId().toString(),
                practice.getSlug(),
                definition.name(),
                practice.getKind().value(),
                group == null
                        ? null
                        : new GroupRefDTO(group.getSlug(), group.getName(), group.getIcon(), group.getColor()),
                practice.getCurrentVersion().getNumber(),
                definition.reviewedBy().by(),
                !practice.isStopped()
                        && FeedbackModeResolver.effectiveModeOf(practice, workspaceMode) == FeedbackMode.AUTOMATIC,
                definition.guidance().whatGoodLooksLike());
    }
}
