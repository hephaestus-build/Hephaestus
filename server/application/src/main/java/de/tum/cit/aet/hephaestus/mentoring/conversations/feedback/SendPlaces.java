package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CommentLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.util.List;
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
    private final CommentLinks links;
    // A personal erasure can already hold a person scope. Its work addresses need their own workspace transaction.
    private final OwnerScope owners;

    /**
     * The place of a send: the comment when the tool confirmed it, or its work when the tool has no address for one
     * comment. Work without an address gives the kind of the work, which names the tool, and the id of the comment.
     * While the tool did not confirm the comment: the work, with the remark that nobody knows. Empty when the tool has
     * nothing of it.
     */
    public Optional<ExternalDelivery> of(
            long workspaceId, long itemId, String key, Intent.Kind kind, Intent.State state, @Nullable String receipt) {
        if (kind == Intent.Kind.TAKE_BACK) return Optional.empty();
        owners.ofWorkspaceJob(workspaceId);
        return switch (state) {
            case CONFIRMED -> {
                String comment = Objects.requireNonNull(receipt);
                yield Optional.of(new ExternalDelivery(
                        workspaceId,
                        commentLink(workspaceId, itemId, comment)
                                .or(() -> label(workspaceId, itemId).map(ItemLabel::url))
                                .orElseGet(() -> kind(workspaceId, itemId) + comment)));
            }
            case ATTEMPTING, UNCERTAIN -> Optional.of(unchecked(workspaceId, itemId, key));
            case SAVED, FAILED, NOT_ATTEMPTED -> Optional.empty();
        };
    }

    /** The address of the comment itself. Empty when its work has none any more, or its tool gives none. */
    public Optional<String> link(long workspaceId, long itemId, String receipt) {
        owners.ofWorkspaceJob(workspaceId);
        return commentLink(workspaceId, itemId, receipt);
    }

    private Optional<String> commentLink(long workspaceId, long itemId, String receipt) {
        return label(workspaceId, itemId)
                .filter(label -> label.integration() != null && label.url() != null)
                .map(label -> links.link(
                        Objects.requireNonNull(label.integration()), Objects.requireNonNull(label.url()), receipt));
    }

    private ExternalDelivery unchecked(long workspaceId, long itemId, String key) {
        String url = label(workspaceId, itemId).map(ItemLabel::url).orElse("");
        return new ExternalDelivery(workspaceId, "feedback-copy:" + key + (url.isEmpty() ? "" : "?on=" + url));
    }

    private String kind(long workspaceId, long itemId) {
        return work.items(workspaceId, Set.of(itemId)).stream()
                .map(row -> row.kind() + " ")
                .findFirst()
                .orElse("");
    }

    private Optional<ItemLabel> label(long workspaceId, long itemId) {
        return work.items(workspaceId, Set.of(itemId)).stream()
                .map(row -> new ItemRef(workspaceId, row.id(), new ItemKind(row.kind()), row.connectionId()))
                .flatMap(item -> labels.labels(workspaceId, List.of(item)).values().stream())
                .findFirst();
    }
}
