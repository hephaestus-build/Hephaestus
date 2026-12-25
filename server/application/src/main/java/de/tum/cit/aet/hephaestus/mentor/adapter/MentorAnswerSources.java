package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.AnswerSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.AnswerSources;
import de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoals;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttemptBasisEdgeRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads an answer's sources from the basis edges of the attempt that wrote it, and rechecks each one. Only a goal has
 * a recheck today. The unit that first records another kind for a personal attempt adds its recheck here, and until
 * then that kind reads as not available.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorAnswerSources implements AnswerSources {

    private final MentorAttemptBasisEdgeRepository edges;
    private final PersonalGoals goals;

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Map<UUID, List<Source>> of(long accountId, Collection<UUID> basisIds) {
        if (basisIds.isEmpty()) return Map.of();
        Map<UUID, Set<Ref>> read = new HashMap<>();
        for (var edge : edges.personalEdges(accountId, basisIds)) {
            read.computeIfAbsent(edge.getAttempt(), attempt -> new LinkedHashSet<>())
                    .add(new Ref(BasisKind.valueOf(edge.getKind()), edge.getRefId()));
        }
        if (read.isEmpty()) return Map.of();
        boolean goalRead = read.values().stream().flatMap(Set::stream).anyMatch(ref -> ref.kind() == BasisKind.GOAL);
        @Nullable UUID kept = goalRead ? goals.keptGoalId(accountId) : null;
        Map<UUID, List<Source>> sources = new HashMap<>();
        read.forEach((basis, refs) -> {
            List<Source> list = new ArrayList<>(refs.size());
            for (Ref ref : refs) {
                AnswerSourceKind kind = shown(ref.kind());
                if (kind != null) {
                    list.add(new Source(
                            kind,
                            ref.kind() == BasisKind.GOAL
                                    && kept != null
                                    && ref.id().equals(kept.toString())));
                }
            }
            sources.put(basis, List.copyOf(list));
        });
        return sources;
    }

    /**
     * The kind as the person names it. A summary is part of the conversation, which the app names in its fixed line,
     * and a review or a handoff reaches only a team's attempt, so none of them is shown.
     */
    static @Nullable AnswerSourceKind shown(BasisKind kind) {
        return switch (kind) {
            case GOAL -> AnswerSourceKind.GOAL;
            case VERSION -> AnswerSourceKind.WORK_ITEM;
            case RESULT -> AnswerSourceKind.OBSERVATION;
            case ADVICE -> AnswerSourceKind.ADVICE;
            case PROBLEM -> AnswerSourceKind.PROBLEM;
            case DECISION -> AnswerSourceKind.DECISION;
            case MESSAGE -> AnswerSourceKind.MESSAGE;
            case SUMMARY, REVIEW, HANDOFF -> null;
        };
    }

    /** One source by kind and id; an attempt that read it twice used it once. */
    private record Ref(BasisKind kind, String id) {}
}
