package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory.AccountView;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.OwnFeedbackFlagDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.practices.feedback.response.FeedbackResponseRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The developer's own state on their feedback: their answer and their active flag. A page that lists feedback reads
 * the state of all its pieces at once, so it travels with the feedback and the page sends no read per piece.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OwnFeedbackState {
    private final FeedbackFlagRepository flags;
    private final FeedbackResponseRepository responses;
    private final AccountDirectory accounts;

    /** The current answer of each of these pieces that has one. The caller checked access. */
    @Transactional(readOnly = true)
    public Map<UUID, FeedbackResponseDTO> answers(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return Map.of();
        return responses.findCurrentForFeedbackIds(workspaceId, feedbackIds).stream()
                .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponseDTO::from));
    }

    /** The answer that each of these replaced pieces held when newer feedback replaced it. */
    @Transactional(readOnly = true)
    public Map<UUID, FeedbackResponseDTO> answersAtReplacement(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return Map.of();
        return responses.findAtReplacement(workspaceId, feedbackIds).stream()
                .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponseDTO::from));
    }

    /** The active flag of each of these pieces that has one, as the developer sees it. The caller checked access. */
    @Transactional(readOnly = true)
    public Map<UUID, OwnFeedbackFlagDTO> flags(long workspaceId, long developerId, Collection<UUID> feedbackIds) {
        var active = active(workspaceId, feedbackIds);
        Map<UUID, OwnFeedbackFlagDTO> views = new LinkedHashMap<>();
        active.forEach((id, flag) -> views.put(id, flag.view(developerId)));
        return views;
    }

    Map<UUID, ActiveFlag> active(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return Map.of();
        var rows = flags.findActiveReaders(workspaceId, Set.copyOf(feedbackIds));
        var people = accounts.findAll(rows.stream()
                .map(FeedbackFlagRepository.ActiveFlagReader::accountId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        Map<UUID, ActiveFlag> byFeedback = new LinkedHashMap<>();
        rows.stream()
                .collect(Collectors.groupingBy(
                        FeedbackFlagRepository.ActiveFlagReader::feedbackId, LinkedHashMap::new, Collectors.toList()))
                .forEach((id, readers) -> {
                    var first = readers.getFirst();
                    var named = readers.stream()
                            .map(FeedbackFlagRepository.ActiveFlagReader::accountId)
                            .filter(Objects::nonNull)
                            .map(people::get)
                            .filter(Objects::nonNull)
                            .filter(reader -> !reader.erased())
                            .toList();
                    byFeedback.put(id, new ActiveFlag(first.flaggedAt(), first.note(), first.readerCount(), named));
                });
        return byFeedback;
    }

    /** The readers a new flag names, by these account ids, without the erased ones. */
    List<AccountView> readers(List<Long> readerIds) {
        if (readerIds.isEmpty()) return List.of();
        var people = accounts.findAll(readerIds);
        return readerIds.stream()
                .map(people::get)
                .filter(Objects::nonNull)
                .filter(reader -> !reader.erased())
                .toList();
    }

    record ActiveFlag(Instant flaggedAt, @Nullable String note, int readerCount, List<AccountView> readers) {
        /** The developer reads themselves as "you", and a reader whose account is gone as "a former admin". */
        OwnFeedbackFlagDTO view(long developerId) {
            List<String> names = new ArrayList<>();
            readers.forEach(reader -> names.add(reader.id() == developerId ? "you" : reader.displayName()));
            names.addAll(Collections.nCopies(readerCount - readers.size(), "a former admin"));
            return new OwnFeedbackFlagDTO(note, flaggedAt, List.copyOf(names));
        }

        Set<Long> readerIds() {
            return readers.stream().map(AccountView::id).collect(Collectors.toUnmodifiableSet());
        }
    }
}
