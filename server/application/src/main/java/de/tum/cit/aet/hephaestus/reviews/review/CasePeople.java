package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.SuppressedPeople;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the people whose data a trial or saved case holds allow now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CasePeople {
    private final SuppressedPeople suppressed;
    private final PersonAiChoices choices;
    private final Removals removals;
    private final ReviewItemRepository items;
    private final ReviewItemCustody custody;
    private final List<SourcePeople> sources;

    /** An opt-out can leave a readable thread while erasure of the trial's copy waits. */
    boolean withholdsCopy(Review trial) {
        long ws = trial.getWorkspaceId();
        return sources.stream()
                .filter(source -> source.itemKinds().contains(trial.getItemKind()))
                .anyMatch(source -> source.withholdsCopy(ws, trial.getCreatedAt(), () -> {
                    var members = items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(ws, trial.getId());
                    var copies = custody.custodies(ws, members).values();
                    if (copies.isEmpty() && !trial.getStatus().isTerminal()) return Optional.empty();
                    return Optional.of(copies.stream()
                            .flatMap(record -> record.copiedIdentities().stream())
                            .toList());
                }));
    }

    /** Whether one of them was removed, or wrote part of the work and chose No AI. */
    boolean anyRefuses(CaseAccess.Dependencies deps) {
        return suppressed.isSuppressed(deps.identities())
                || choices.anyRefusesAi(deps.writers())
                || deps.roles().stream().anyMatch(i -> removals.isRemoved(i.providerId(), i.subject(), i.teamId()));
    }
}
