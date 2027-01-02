package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where the comments of a shared session are outside Hephaestus. The erasure of a person deletes the send, but the
 * comment stays in the tool, so an administrator reads its place and removes it there.
 */
@Service
@OwnerScope.StoredOwnerOperation
@Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
@RequiredArgsConstructor
public class SendPlaces {
    private final WorkItems work;
    private final RegisteredItemLabels labels;
    private final OwnerScope owners;

    // A personal erasure can already hold a person scope. Its work addresses need their own workspace transaction.
    public Map<Long, String> urls(long workspaceId, Set<Long> itemIds) {
        if (itemIds.isEmpty()) return Map.of();
        owners.ofWorkspaceJob(workspaceId);
        var items = work.items(workspaceId, itemIds).stream()
                .map(row -> new ItemRef(workspaceId, row.id(), new ItemKind(row.kind()), row.connectionId()))
                .toList();
        var urls = new HashMap<Long, String>();
        labels.labels(workspaceId, items).forEach((id, label) -> {
            if (label.url() != null) urls.put(id, label.url());
        });
        return urls;
    }

    /**
     * The place of a send: the work when the comment is there, and the work with the remark that nobody knows while the
     * tool did not confirm the comment. Work without an address gives the kind of the work, which names the tool, and the id
     * of the comment. Empty when the tool has nothing of it.
     */
    public Optional<ExternalDelivery> of(
            long workspaceId, long itemId, String key, Intent.Kind kind, Intent.State state, @Nullable String receipt) {
        if (kind == Intent.Kind.TAKE_BACK) return Optional.empty();
        return switch (state) {
            case CONFIRMED -> {
                String url = url(workspaceId, itemId);
                yield Optional.of(new ExternalDelivery(
                        workspaceId,
                        url.isEmpty() ? kind(workspaceId, itemId) + Objects.requireNonNull(receipt) : url));
            }
            case ATTEMPTING, UNCERTAIN -> Optional.of(unchecked(workspaceId, itemId, key));
            case SAVED, FAILED, NOT_ATTEMPTED -> Optional.empty();
        };
    }

    private ExternalDelivery unchecked(long workspaceId, long itemId, String key) {
        String url = url(workspaceId, itemId);
        return new ExternalDelivery(workspaceId, "feedback-copy:" + key + (url.isEmpty() ? "" : "?on=" + url));
    }

    private String kind(long workspaceId, long itemId) {
        return work.items(workspaceId, Set.of(itemId)).stream()
                .map(row -> row.kind() + " ")
                .findFirst()
                .orElse("");
    }

    private String url(long workspaceId, long itemId) {
        return urls(workspaceId, Set.of(itemId)).getOrDefault(itemId, "");
    }
}
