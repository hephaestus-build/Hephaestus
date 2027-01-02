package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPlaceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Who may have the place that a resource points to. Context asks the tool with the account of the reader, so the caller
 * holds no transaction. Each answer with the text of an entry passes here.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LearningPlaces {
    private final OpenableItems items;

    /** Which of these texts must not name their place to the signed-in reader. The tools are asked once for all. */
    public Predicate<LearningContentDTO> hidden(WorkspaceContext ctx, Stream<LearningContentDTO> texts) {
        var places =
                texts.map(LearningContentDTO::place).filter(Objects::nonNull).toList();
        var open = open(ctx, places);
        return text -> isHidden(text.place(), open);
    }

    boolean hides(WorkspaceContext ctx, @Nullable LearningPlaceDTO place) {
        return place != null && isHidden(place, open(ctx, List.of(place)));
    }

    private static boolean isHidden(@Nullable LearningPlaceDTO place, Set<Long> open) {
        return place != null && !open.contains(place.item());
    }

    private Set<Long> open(WorkspaceContext ctx, List<LearningPlaceDTO> places) {
        if (places.isEmpty()) return Set.of();
        var wanted = places.stream().map(LearningPlaceDTO::item).collect(Collectors.toSet());
        return SecurityUtils.getCurrentAccountId()
                .map(account -> items.open(ctx.id(), account, wanted).items())
                .orElse(Set.of());
    }

    /** Nobody points others to an item that they cannot open themselves. */
    void requireOpen(WorkspaceContext ctx, LearningContentDTO content) {
        if (hides(ctx, content.place()))
            throw new InvalidInputException("You cannot open this item. Choose another one.");
    }
}
