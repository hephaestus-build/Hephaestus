package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.practice.dto.ChangePracticeSendingRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.FeedbackModeRollupDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.SetFeedbackModeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeRollupService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

/** How the workspace's practices deliver feedback: the rollup of their feedback modes, and one practice's own mode. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practices")
@RequiredArgsConstructor
@ConditionalOnServerRole
@Tag(name = "practice-catalog")
public class PracticeFeedbackModeController {
    private final PracticeService practices;
    private final FeedbackModeRollupService modes;
    private final CatalogOriginPresenter presenter;

    @GetMapping("/feedback-modes")
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "getFeedbackModeRollup")
    public FeedbackModeRollupDTO modes(WorkspaceContext ctx) {
        return modes.rollup(ctx.id());
    }

    @PatchMapping("/feedback-modes")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_USAGE")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "changePracticeSending", summary = "Change sending for selected practices")
    public void changeSending(WorkspaceContext ctx, @RequestBody @Valid ChangePracticeSendingRequestDTO input) {
        practices.changeSending(ctx, input);
    }

    @PatchMapping("/{practiceSlug}/feedback-mode")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "PRACTICE_USAGE")
    @Operation(operationId = "setPracticeFeedbackMode")
    public PracticeDTO mode(
            WorkspaceContext ctx,
            @PathVariable String practiceSlug,
            @RequestBody @Valid SetFeedbackModeRequestDTO input) {
        return presenter.present(
                ctx.id(), practices.setFeedbackMode(ctx, practiceSlug, input.feedbackMode(), input.workCopyEnabled()));
    }
}
