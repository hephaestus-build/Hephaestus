package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.adapter.SuppressedPeople;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** What the people whose data a trial or saved case holds allow now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CasePeople {
    private final SuppressedPeople suppressed;
    private final PersonAiChoices choices;
    private final Removals removals;
    private final PersonIdentityResolver identities;
    private final People people;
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
                || refusesParts(deps.partWriters())
                || deps.roles().stream().anyMatch(i -> removals.isRemoved(i.serverId(), i.subject(), i.teamId()));
    }

    private boolean refusesParts(Set<PersonIdentity> writers) {
        if (writers.isEmpty()) return false;
        var accounts = new HashSet<Long>();
        for (var writer : writers) {
            if (removals.isRemoved(writer.serverId(), writer.subject(), writer.teamId())) return true;
            try {
                identities.accountFor(writer).ifPresent(accounts::add);
            } catch (ResponseStatusException conflict) {
                if (conflict.getStatusCode().value() == HttpStatus.CONFLICT.value()) return true;
                throw conflict;
            }
        }
        if (accounts.isEmpty()) return false;
        var views = people.findAll(accounts);
        return !views.keySet().containsAll(accounts)
                || views.values().stream().anyMatch(view -> view.erased() || view.aiChoice() == AiChoice.NO_AI);
    }
}
