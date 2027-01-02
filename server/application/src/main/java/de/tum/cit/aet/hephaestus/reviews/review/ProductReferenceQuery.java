package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class ProductReferenceQuery {

    private final WorkItems rows;
    private final WorkspaceMemberships members;
    private final AccountReferenceService accountReferences;
    private final RegisteredItemLabels labels;
    private final List<ItemReferenceSource> sources;

    @Transactional(readOnly = true)
    public Map<Long, ItemRefDTO> items(long workspaceId, Collection<Long> ids) {
        return references(read(workspaceId, ids));
    }

    /** A model gets only the neutral name or number that the source allows. */
    @Transactional(readOnly = true)
    public Map<Long, String> modelLabels(long workspaceId, Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        var refs = rows.items(workspaceId, Set.copyOf(ids)).stream()
                .map(row -> ProductItemQuery.ref(workspaceId, row))
                .toList();
        return labels.modelLabels(workspaceId, refs).values().stream()
                .filter(label -> label.integration() != null)
                .collect(Collectors.toMap(
                        ItemLabel::itemId, label -> label.withoutTitle().label()));
    }

    private static Map<Long, ItemRefDTO> references(Map<Long, ReferencedItem> items) {
        return items.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, entry -> entry.getValue().reference()));
    }

    /** {@link #items} with the stored identity that produced each reference, from the same read. */
    @Transactional(readOnly = true)
    public Map<Long, ReferencedItem> referenced(long workspaceId, Collection<Long> ids) {
        return read(workspaceId, ids);
    }

    private Map<Long, ReferencedItem> read(long workspaceId, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<StoredItem> stored = rows.items(workspaceId, Set.copyOf(ids)).stream()
                .map(row -> new StoredItem(ProductItemQuery.ref(workspaceId, row), row.removedAt(), row.parentId()))
                .toList();
        var refs = stored.stream().map(StoredItem::ref).toList();
        var account = SecurityUtils.getCurrentAccountId();
        Map<Long, ProviderReference> visible = account.isEmpty()
                ? Map.of()
                : sources.stream()
                        .flatMap(source -> source.references(workspaceId, account.get(), refs).entrySet().stream())
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return stored.stream().collect(Collectors.toMap(item -> item.ref().itemId(), item -> {
            ItemRef ref = item.ref();
            return new ReferencedItem(
                    ref,
                    new ItemRefDTO(
                            Long.toString(ref.itemId()),
                            ref.kind().value(),
                            item.parentId() != null && visible.get(ref.itemId()) instanceof ProviderReference.Visible
                                    ? Long.toString(item.parentId())
                                    : null,
                            item.removedAt(),
                            admitted(item, visible.get(ref.itemId()))));
        }));
    }

    private static ProviderReference admitted(StoredItem item, @Nullable ProviderReference reference) {
        if (reference instanceof ProviderReference.Visible visible
                && (item.removedAt() == null || "REMOVED".equals(visible.availability()))) return visible;
        return ProviderReference.UNAVAILABLE;
    }

    /** A reference for display and the identity it was read from; a removed item keeps both. */
    @NamedInterface(name = "review", propagate = false)
    public record ReferencedItem(ItemRef ref, ItemRefDTO reference) {
        public boolean active() {
            return reference.removedAt() == null;
        }
    }

    @Transactional(readOnly = true)
    public Map<Long, ReviewPersonDTO> developers(long workspaceId, Collection<Long> ids) {
        return ids.isEmpty() ? Map.of() : developersOf(workspaceId, members.accountIdsEverJoined(workspaceId, ids));
    }

    private Map<Long, ReviewPersonDTO> developersOf(long workspaceId, Collection<Long> eligible) {
        return accounts(workspaceId, eligible).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> {
                    var account = entry.getValue();
                    return new ReviewPersonDTO(
                            account.id(),
                            account.displayName(),
                            account.avatarUrl(),
                            account.identities().stream()
                                    .map(ProviderIdentityRefDTO::reference)
                                    .toList());
                }));
    }

    private record StoredItem(
            ItemRef ref,
            @Nullable Instant removedAt,
            @Nullable Long parentId) {}

    public Map<Long, AccountRefDTO> accounts(long workspaceId, Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return accountReferences.references(workspaceId, ids);
    }
}
