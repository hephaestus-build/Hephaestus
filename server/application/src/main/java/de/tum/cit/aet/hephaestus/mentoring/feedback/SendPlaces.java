package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where the comments of a shared session are outside Hephaestus. The erasure of a person deletes the send, but the
 * comment stays in the tool, so an administrator reads its place and removes it there.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SendPlaces {
    private final DeclaredActions actions;
    private final WorkItems work;
    private final RegisteredItemLabels labels;

    /**
     * The place of a send: the work when the comment is there, and the work with the remark that nobody knows while the
     * tool did not confirm the comment. Empty when the tool has nothing of it.
     */
    @Transactional(readOnly = true)
    public Optional<ExternalDelivery> of(long workspaceId, long itemId, String key) {
        // A removal writes no comment. What it takes away has a send of its own.
        if (DeclaredActions.takesBack(key)) return Optional.empty();
        var action = actions.find(workspaceId, key).orElse(null);
        if (action == null) return Optional.empty();
        return switch (action.outcome()) {
            case CONFIRMED -> {
                String url = url(workspaceId, itemId);
                yield Optional.of(new ExternalDelivery(
                        workspaceId, url.isEmpty() ? action.tool() + " " + action.nativeId() : url));
            }
            case PENDING, UNCERTAIN -> Optional.of(unchecked(workspaceId, itemId, key));
            case FAILED, NOT_ATTEMPTED, REMOVED, UNDONE -> Optional.empty();
        };
    }

    /** The page of the request reads this form: it says that a comment may be on the work, and links the work. */
    private ExternalDelivery unchecked(long workspaceId, long itemId, String key) {
        String url = url(workspaceId, itemId);
        return new ExternalDelivery(workspaceId, "feedback-copy:" + key + (url.isEmpty() ? "" : "?on=" + url));
    }

    private String url(long workspaceId, long itemId) {
        return work.items(workspaceId, Set.of(itemId)).stream()
                .map(row -> new ItemRef(
                        workspaceId,
                        row.id(),
                        new ItemKind(row.kind()),
                        row.sourceId(),
                        row.parentId(),
                        row.connectionId(),
                        row.sourceTool()))
                .flatMap(item -> labels.labels(workspaceId, List.of(item)).values().stream())
                .flatMap(label -> Optional.ofNullable(label.url()).stream())
                .findFirst()
                .orElse("");
    }
}
