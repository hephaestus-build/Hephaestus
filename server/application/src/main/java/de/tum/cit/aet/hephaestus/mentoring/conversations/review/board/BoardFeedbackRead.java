package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Reads what the feedback of a board review may rest on now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardFeedbackRead {
    private final BoardFindings findings;
    private final StoppedFindings stopped;
    private final ObjectMapper json;

    public sealed interface Read {}

    public record Found(BoardFeedbackPacket packet) implements Read {}

    public record Silent(BoardSilence reason) implements Read {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Read read(long workspace, long item, UUID review) {
        var found = findings.ofReview(workspace, item, review);
        if (found.isEmpty()) return new Silent(BoardSilence.NOTHING_TO_SAY);
        var current = wanted(workspace, found);
        if (current.isEmpty()) return new Silent(BoardSilence.WORKFLOW_OFF);
        var previous = findings.previous(workspace, item, review)
                .map(earlier -> new BoardFeedbackPacket.Previous(
                        earlier, wanted(workspace, findings.ofReview(workspace, item, earlier))))
                .orElse(null);
        return BoardFeedbackPacket.of(json, review, current, previous)
                .<Read>map(Found::new)
                .orElseGet(() -> new Silent(BoardSilence.TOO_LARGE));
    }

    /** @return false when a Finding of the packet no longer holds. Otherwise it holds until the transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(long workspace, BoardFeedbackPacket packet) {
        return findings.hold(workspace, packet.findings());
    }

    /** Without the Findings of a Workflow that an admin turned off. */
    private List<BoardFindings.Found> wanted(long workspace, List<BoardFindings.Found> found) {
        var off = stopped.among(
                workspace, found.stream().map(BoardFindings.Found::versionId).toList());
        return found.stream().filter(one -> !off.contains(one.versionId())).toList();
    }
}
