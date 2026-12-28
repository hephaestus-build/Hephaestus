package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPersonDTO;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final ReviewMemberRepository members;
    private final AccountReferenceService accountReferences;
    private final RegisteredItemLabels labels;
    private final ItemDescriptorRegistry catalog;

    @Transactional(readOnly = true)
    public Map<Long, ItemRefDTO> items(long workspaceId, Collection<Long> ids) {
        return references(read(workspaceId, ids, false));
    }

    /**
     * {@link #items} for a model to read: the reference of each item, without its title. Work without a number also has
     * no container: that is a name which people write, such as a collection or a channel.
     */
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
        List<StoredItem> stored = rows.items(workspaceId, Set.copyOf(ids)).stream()
                .map(row -> new StoredItem(ProductItemQuery.ref(workspaceId, row), row.removedAt()))
                .toList();
        var refs = stored.stream().map(StoredItem::ref).toList();
        Map<Long, ItemLabel> named =
                forModel ? labels.modelLabels(workspaceId, refs) : labels.labels(workspaceId, refs);
        return stored.stream().collect(Collectors.toMap(item -> item.ref().itemId(), item -> {
            ItemRef ref = item.ref();
            ItemLabel label = named.get(ref.itemId());
            if (forModel && label != null) label = label.withoutTitle();
            String fallback = catalog.descriptorFor(ref.kind())
                    .map(descriptor -> descriptor.words().displayName())
                    .orElse("Item");
            return new ReferencedItem(
                    ref,
                    new ItemRefDTO(
                            Long.toString(ref.itemId()),
                            ref.kind().value(),
                            ref.parentId() == null ? null : Long.toString(ref.parentId()),
                            label == null ? null : label.integration(),
                            label == null ? fallback : label.label(),
                            label == null || forModel ? null : label.title(),
                            label == null ? null : label.url(),
                            label == null || (forModel && label.number() == null) ? null : label.container(),
                            ref.path(),
                            item.removedAt()));
        }));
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
        return ids.isEmpty() ? Map.of() : developersOf(workspaceId, members.memberAccountIds(workspaceId, ids));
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
