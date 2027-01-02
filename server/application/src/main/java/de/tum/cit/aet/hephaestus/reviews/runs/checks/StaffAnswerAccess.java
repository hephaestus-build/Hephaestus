package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.RunCheckCustody;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.ActivityAnswerRepository.Answer;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** A filter on an answer or on a response must not reveal evidence the reader cannot open. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class StaffAnswerAccess {
    private final ActivityAnswerRepository answers;
    private final ReviewRepository reviews;
    private final RunCheckCustody custody;
    private final CheckSourceAuthorization sources;

    public Set<UUID> permitted(long workspace, long reader, Set<UUID> ids, QuoteAccess open) {
        if (ids.isEmpty()) return Set.of();
        var rows = answers.ofChecks(workspace, ids).stream()
                .filter(row -> row.supported()
                        && row.run() != null
                        && open.mayOpen(row.item())
                        && row.proof().stream().allMatch(source -> open.mayQuote(source.item(), source.connection())))
                .toList();
        if (rows.isEmpty()) return Set.of();
        var found = reviews
                .findByWorkspaceIdAndIdIn(
                        workspace, rows.stream().map(Answer::review).collect(Collectors.toSet()))
                .stream()
                .filter(review ->
                        review.getWorkspaceId() == workspace && review.getAudience() == ReviewAudience.OPERATIONAL)
                .collect(Collectors.toMap(Review::getId, Function.identity()));
        var runs = new HashMap<UUID, Review>();
        for (var row : rows) {
            var review = found.get(row.review());
            var run = row.run();
            if (review != null && review.getItemId() == row.item() && run != null) runs.put(run, review);
        }
        if (runs.isEmpty()) return Set.of();
        return sources.permitsAnswers(workspace, rows, custody.answerAccounts(workspace, reader, runs));
    }
}
