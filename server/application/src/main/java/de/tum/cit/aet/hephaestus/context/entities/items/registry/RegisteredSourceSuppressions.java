package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Asks the one holder of each item kind whom a source names, and Accounts which of these people are restricted. */
@Component
class RegisteredSourceSuppressions implements SourceSuppressions {
    private static final Logger log = LoggerFactory.getLogger(RegisteredSourceSuppressions.class);

    private final List<SourcePeople> holders;
    private final Removals people;
    /** The kinds whose missing holder this process logged already, so a read of many sources logs it once. */
    private final Set<String> unattributedKindsLogged = ConcurrentHashMap.newKeySet();

    RegisteredSourceSuppressions(List<SourcePeople> holders, Removals people) {
        var kinds = holders.stream()
                .flatMap(holder -> holder.itemKinds().stream()
                        .map(kind -> holder instanceof SourcePeople.Documents documents
                                ? documents.tool() + ":" + kind
                                : kind))
                .toList();
        if (kinds.size() != new HashSet<>(kinds).size()) {
            throw new IllegalStateException("Each item kind requires exactly one person source attribution owner");
        }
        this.holders = List.copyOf(holders);
        this.people = people;
    }

    @Override
    public SourceSuppression cause(ItemRef item) {
        if (hasDocumentHolder(item.kind())) return document(item);
        if (!(holder(item.kind().value()) instanceof SourcePeople.Indexed indexed))
            return SourceSuppression.ATTRIBUTION_UNKNOWN;
        var source = indexed.selectedSources(item.workspaceId(), List.of(item)).get(item);
        if (source == null) return SourceSuppression.ATTRIBUTION_UNKNOWN;
        return cause(item.workspaceId(), item.kind().value(), source);
    }

    @Override
    public Set<Long> suppressedItems(long workspaceId, ItemKind kind, Collection<ItemRef> items) {
        var selected = items.stream()
                .filter(item -> item.workspaceId() == workspaceId && kind.equals(item.kind()))
                .toList();
        if (hasDocumentHolder(kind))
            return items.stream()
                    .filter(item -> item.workspaceId() != workspaceId
                            || !kind.equals(item.kind())
                            || document(item).suppressed())
                    .map(ItemRef::itemId)
                    .collect(Collectors.toSet());
        if (!(holder(kind.value()) instanceof SourcePeople.Indexed indexed))
            return items.stream().map(ItemRef::itemId).collect(Collectors.toSet());
        var rows = indexed.selectedSources(workspaceId, selected);
        var ids = selected.stream().map(rows::get).filter(Objects::nonNull).collect(Collectors.toSet());
        var restricted = suppressed(workspaceId, kind.value(), ids);
        return items.stream()
                .filter(item -> item.workspaceId() != workspaceId
                        || !kind.equals(item.kind())
                        || !rows.containsKey(item)
                        || restricted.contains(rows.get(item)))
                .map(ItemRef::itemId)
                .collect(Collectors.toSet());
    }

    private boolean hasDocumentHolder(ItemKind kind) {
        return holders.stream()
                .anyMatch(holder -> holder instanceof SourcePeople.Documents
                        && holder.itemKinds().contains(kind.value()));
    }

    private SourceSuppression document(ItemRef item) {
        if (item.connectionId() == null) return SourceSuppression.ATTRIBUTION_UNKNOWN;
        for (var holder : holders) {
            if (holder instanceof SourcePeople.Documents documents
                    && documents.tool().equals(item.sourceTool())
                    && documents.itemKinds().contains(item.kind().value())) {
                var id = documents.documentId(item).orElse(null);
                if (id == null) return SourceSuppression.ATTRIBUTION_UNKNOWN;
                return restricted(documents, item.workspaceId(), item.kind().value(), List.of(id))
                                .isEmpty()
                        ? SourceSuppression.NONE
                        : SourceSuppression.PERSON_RESTRICTED;
            }
        }
        return SourceSuppression.ATTRIBUTION_UNKNOWN;
    }

    @Override
    public boolean isSuppressed(long workspaceId, String itemKind, long sourceId) {
        return cause(workspaceId, itemKind, sourceId).suppressed();
    }

    @Override
    public SourceSuppression cause(long workspaceId, String itemKind, long sourceId) {
        var holder = holder(itemKind);
        if (holder == null) return SourceSuppression.ATTRIBUTION_UNKNOWN;
        return restricted(holder, workspaceId, itemKind, List.of(sourceId)).isEmpty()
                ? SourceSuppression.NONE
                : SourceSuppression.PERSON_RESTRICTED;
    }

    @Override
    public Set<Long> suppressed(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Set.of();
        var holder = holder(itemKind);
        return holder == null ? Set.copyOf(sourceIds) : restricted(holder, workspaceId, itemKind, sourceIds);
    }

    /** The one holder of the kind, or null when none attributes it, logged once for each kind in this process. */
    private @Nullable SourcePeople holder(String itemKind) {
        for (var holder : holders)
            if (!(holder instanceof SourcePeople.Documents)
                    && holder.itemKinds().contains(itemKind)) return holder;
        if (unattributedKindsLogged.add(itemKind)) {
            // The kind alone: a source id, a person or an account must not reach the log.
            log.atError()
                    .addKeyValue("event.name", "person_data.source_owner_missing")
                    .addKeyValue("item.kind", itemKind)
                    .log("No person source attribution owner for an item kind; its sources are suppressed");
        }
        return null;
    }

    /**
     * The sources among {@code sourceIds} that are a restricted person's: an erasure took their author off them, or
     * their attribution names an account that a restriction holds, checked for all sources in one read, or a restricted
     * native identity.
     */
    private Set<Long> restricted(SourcePeople holder, long workspaceId, String itemKind, Collection<Long> sourceIds) {
        Set<Long> suppressed = new HashSet<>(holder.sourcesOfErasedAuthors(workspaceId, itemKind, sourceIds));
        var accounts = holder.accountsForSources(workspaceId, itemKind, sourceIds);
        var restrictedAccounts = people.removedAccounts(
                accounts.values().stream().flatMap(Set::stream).collect(Collectors.toSet()));
        accounts.forEach((sourceId, named) -> {
            if (named.stream().anyMatch(restrictedAccounts::contains)) suppressed.add(sourceId);
        });
        var unsettled =
                sourceIds.stream().filter(id -> !suppressed.contains(id)).toList();
        if (unsettled.isEmpty()) return Set.copyOf(suppressed);
        Map<PersonIdentity, Boolean> checked = new HashMap<>();
        holder.identitiesForSources(workspaceId, itemKind, unsettled).forEach((sourceId, identities) -> {
            if (identities.stream()
                    .anyMatch(identity -> checked.computeIfAbsent(
                            identity, key -> people.isRemoved(key.serverId(), key.subject(), key.teamId()))))
                suppressed.add(sourceId);
        });
        return Set.copyOf(suppressed);
    }
}
