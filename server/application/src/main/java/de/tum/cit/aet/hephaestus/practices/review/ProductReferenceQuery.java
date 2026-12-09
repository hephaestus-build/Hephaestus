package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.core.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.core.auth.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.framework.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewPersonDTO;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ProductReferenceQuery {

    private final ProductItemRepository rows;
    private final AccountReferenceService accountReferences;
    private final RegisteredItemLabels labels;
    private final ItemDescriptorRegistry catalog;

    @Transactional(readOnly = true)
    public Map<Long, ItemRefDTO> items(long workspaceId, Collection<Long> ids) {
        return references(read(workspaceId, ids, false));
    }

    /** {@link #items} for a model to read: a title keeps no words that a capture would leave out. */
    @Transactional(readOnly = true)
    public Map<Long, ItemRefDTO> modelItems(long workspaceId, Collection<Long> ids) {
        return references(read(workspaceId, ids, true));
    }

    private static Map<Long, ItemRefDTO> references(Map<Long, ReferencedItem> items) {
        return items.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, entry -> entry.getValue().reference()));
    }

    /** {@link #items} with the stored identity that produced each reference, from the same read. */
    @Transactional(readOnly = true)
    public Map<Long, ReferencedItem> referenced(long workspaceId, Collection<Long> ids) {
        return read(workspaceId, ids, false);
    }

    private Map<Long, ReferencedItem> read(long workspaceId, Collection<Long> ids, boolean forModel) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<StoredItem> stored = rows.items(workspaceId, ids).stream()
                .map(row -> new StoredItem(row.ref(workspaceId), row.getRemovedAt()))
                .toList();
        var refs = stored.stream().map(StoredItem::ref).toList();
        Map<Long, ItemLabel> named =
                forModel ? labels.modelLabels(workspaceId, refs) : labels.labels(workspaceId, refs);
        return stored.stream().collect(Collectors.toMap(item -> item.ref().itemId(), item -> {
            ItemRef ref = item.ref();
            ItemLabel label = named.get(ref.itemId());
            String fallback = catalog.descriptorFor(ref.kind())
                    .map(descriptor -> descriptor.displayName())
                    .orElse("Item");
            return new ReferencedItem(
                    ref,
                    new ItemRefDTO(
                            Long.toString(ref.itemId()),
                            ref.kind().value(),
                            ref.parentId() == null ? null : Long.toString(ref.parentId()),
                            label == null ? null : label.integration(),
                            label == null ? fallback : label.label(),
                            label == null ? null : label.title(),
                            label == null ? null : label.url(),
                            label == null ? null : label.container(),
                            ref.path(),
                            item.removedAt()));
        }));
    }

    /** A reference for display and the identity it was read from; a removed item keeps both. */
    public record ReferencedItem(ItemRef ref, ItemRefDTO reference) {
        public boolean active() {
            return reference.removedAt() == null;
        }
    }

    @Transactional(readOnly = true)
    public Map<Long, ReviewPersonDTO> developers(long workspaceId, Collection<Long> ids) {
        return ids.isEmpty() ? Map.of() : developersOf(workspaceId, rows.memberAccountIds(workspaceId, ids));
    }

    private Map<Long, ReviewPersonDTO> developersOf(long workspaceId, Collection<Long> eligible) {
        return accounts(workspaceId, eligible).entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> {
                    var account = entry.getValue();
                    var login = account.identities().stream()
                            .map(ProviderIdentityRefDTO::login)
                            .filter(Objects::nonNull)
                            .findFirst()
                            .orElse(null);
                    return new ReviewPersonDTO(account.id(), account.displayName(), account.avatarUrl(), login);
                }));
    }

    private record StoredItem(ItemRef ref, @Nullable Instant removedAt) {}

    public Map<Long, AccountRefDTO> accounts(long workspaceId, Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return accountReferences.references(workspaceId, ids);
    }
}
