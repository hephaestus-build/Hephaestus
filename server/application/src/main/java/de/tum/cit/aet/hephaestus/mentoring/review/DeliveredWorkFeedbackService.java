package de.tum.cit.aet.hephaestus.mentoring.review;

import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DeliveredWorkFeedbackService {
    private final ProductItemQuery items;
    private final ProductReferenceQuery references;
    private final DeliveredFeedback feedback;
    private final Practices practices;
    private final CurrentDeveloperLookup developer;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DeliveredWorkFeedbackDTO get(long ws, String url) {
        var item = items.atUrl(ws, url);
        if (item.isEmpty()) return new DeliveredWorkFeedbackDTO(null, List.of());
        long id = item.get().itemId();
        var ref = references.items(ws, List.of(id)).get(id);
        var account = developer.currentDeveloperId();
        if (account.isEmpty() || ref == null) return new DeliveredWorkFeedbackDTO(ref, List.of());
        var comments = feedback.onWork(ws, account.get(), id);
        if (comments.isEmpty()) return new DeliveredWorkFeedbackDTO(ref, List.of());
        var versions = practices.versions(
                ws, comments.stream().map(DeliveredFeedback.OnWork::version).collect(Collectors.toSet()));
        var pieces = comments.stream()
                .map(comment -> new DeliveredWorkFeedbackItemDTO(
                        comment.finding(),
                        comment.copy().postedAt(),
                        names(versions.get(comment.version())),
                        List.of(comment.copy())))
                .toList();
        return new DeliveredWorkFeedbackDTO(ref, pieces);
    }

    private static List<DeliveredFeedbackPracticeDTO> names(@Nullable VersionFacts version) {
        if (version == null) return List.of();
        return List.of(new DeliveredFeedbackPracticeDTO(
                version.practiceSlug(), Objects.requireNonNullElse(version.title(), version.practiceSlug())));
    }
}
