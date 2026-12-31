package de.tum.cit.aet.hephaestus.mentoring.feedback.page;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackQuotes;
import de.tum.cit.aet.hephaestus.mentoring.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.mentoring.feedback.page.dto.PracticePageFeedbackDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultReaders;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMember()")
@RequestMapping("/practices/feedback/practice-page")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageFeedbackController {

    private final PracticePageFeedbackService feedback;
    private final FeedbackQuotes quotes;
    private final ResultReaders readers;
    private final CurrentDeveloperLookup currentDeveloper;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(operationId = "getOwnPracticePageFeedback", summary = "Read your practice feedback")
    public List<PracticePageCardDTO> getOwnPracticePageFeedback(WorkspaceContext workspace) {
        long workspaceId = workspace.id();
        // The page records a first read, so it is read once. The access to the quoted work is asked after it.
        var cards = feedback.getOwnPracticePageFeedback(workspaceId);
        var worded = cards.stream()
                .filter(PracticePageFeedbackDTO.class::isInstance)
                .map(PracticePageCardDTO::id)
                .toList();
        if (worded.isEmpty()) return cards;
        return readers.withQuotes(workspaceId, currentDeveloper.currentDeveloperIdElseThrow(), access -> {
            var words = quotes.of(workspaceId, worded, access);
            return cards.stream()
                    .map(card -> card instanceof PracticePageFeedbackDTO shown
                            ? shown.withWords(Objects.requireNonNull(words.get(shown.id()))::shown)
                            : card)
                    .toList();
        });
    }
}
