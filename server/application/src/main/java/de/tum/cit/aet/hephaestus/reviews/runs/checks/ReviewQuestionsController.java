package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.OpenFindingDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.QuestionCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.QuestionService.Asked;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

// Membership alone is insufficient: QuestionService asks the tools what this member can open.
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/reviews")
@Tag(name = "Review questions", description = "What the reviews answered over several pieces of work, by question")
@RequiredArgsConstructor
public class ReviewQuestionsController {
    static final int DEFAULT_DAYS = 90;
    private static final String DAYS = "" + DEFAULT_DAYS;

    private final QuestionService questions;

    @Schema(name = "ReviewedWork", description = "Work of the reader, or all work that the reader can open")
    public enum ReviewedWork {
        MINE,
        EVERYONE
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/questions")
    @Operation(
            operationId = "getReviewQuestions",
            summary = "Count the answers by question",
            description =
                    "Each piece of work counts once for a question. Nothing is added up over questions. The work of"
                            + " the reader also has a status for each question.")
    public ResponseEntity<ReviewQuestionsDTO> questions(
            WorkspaceContext workspace,
            @RequestParam ReviewedWork work,
            @RequestParam(required = false) @Nullable Long parentItemId,
            @RequestParam(defaultValue = DAYS) @Min(1) @Max(366) int days) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(questions.questions(asked(workspace, work, parentItemId, days)));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/questions/{questionId}/checks")
    @Operation(
            operationId = "listChecksOfQuestion",
            summary = "List the answers to a question, the newest first",
            description =
                    "A page can have fewer answers than its size, because work that the reader cannot open is left"
                            + " out. Read on while there is a next cursor.")
    public ResponseEntity<CursorPageDTO<QuestionCheckDTO>> checks(
            WorkspaceContext workspace,
            @PathVariable long questionId,
            @RequestParam ReviewedWork work,
            @RequestParam(required = false) @Nullable Long parentItemId,
            @RequestParam(defaultValue = DAYS) @Min(1) @Max(366) int days,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(questions.checks(asked(workspace, work, parentItemId, days), questionId, cursor, size));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/items/{itemId}/checks")
    @Operation(
            operationId = "listChecksOfItem",
            summary = "List the answers about you on one item, newest review first",
            description =
                    "A pull request includes its direct reviews. You must be able to open each item."
                            + " Admins also see only their own answers here."
                            + " Set currentOnly to exclude past answers and show unmet, partly met, then inconclusive answers first.")
    public ResponseEntity<CursorPageDTO<QuestionCheckDTO>> itemChecks(
            WorkspaceContext workspace,
            @PathVariable @Min(1) long itemId,
            @RequestParam(defaultValue = "false") boolean currentOnly,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(questions.itemChecks(
                        workspace.id(),
                        SecurityUtils.getCurrentAccountId().orElseThrow(),
                        itemId,
                        currentOnly,
                        cursor,
                        size));
    }

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping("/findings")
    @Operation(
            operationId = "listOpenFindings",
            summary = "List the findings that stand now, the newest first",
            description = "With an entry, only the findings that name it or count for this outcome. For the"
                    + " work of the reader, the findings that explain an answer about it. A page can have fewer findings"
                    + " than its size. Read on while there is a next cursor.")
    public ResponseEntity<CursorPageDTO<OpenFindingDTO>> findings(
            WorkspaceContext workspace,
            @RequestParam ReviewedWork work,
            @RequestParam(required = false) @Nullable String entry,
            @RequestParam(required = false) @Nullable Long parentItemId,
            @RequestParam(defaultValue = DAYS) @Min(1) @Max(366) int days,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(questions.findings(asked(workspace, work, parentItemId, days), entry, cursor, size));
    }

    private static Asked asked(WorkspaceContext workspace, ReviewedWork work, @Nullable Long parentItem, int days) {
        return new Asked(
                workspace.id(),
                SecurityUtils.getCurrentAccountId().orElseThrow(),
                new Scope(work == ReviewedWork.MINE, parentItem),
                days);
    }
}
