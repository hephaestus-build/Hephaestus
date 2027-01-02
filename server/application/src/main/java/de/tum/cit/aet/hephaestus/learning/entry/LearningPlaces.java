package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPlaceDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Who may have the place that a resource points to. Context asks the tool with the account of the reader, so the caller
 * holds no transaction.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class LearningPlaces {
    private final OpenableItems items;

    boolean canOpen(WorkspaceContext ctx, LearningPlaceDTO place) {
        return SecurityUtils.getCurrentAccountId()
                .filter(account -> items.open(ctx.id(), account, Set.of(place.item()))
                        .items()
                        .contains(place.item()))
                .isPresent();
    }

    /** Nobody points others to an item that they cannot open themselves. */
    void requireOpen(WorkspaceContext ctx, LearningContentDTO content) {
        var place = content.place();
        if (place != null && !canOpen(ctx, place))
            throw new InvalidInputException("You cannot open this item. Choose another one.");
    }
}
