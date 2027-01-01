package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.commands.spi.ActionTargets;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class EvidenceAdapter implements Evidence, ActionTargets {
    /** The number that a tool gives a pull request in its repository, after the tool's own id of the repository. */
    private static final Pattern ACTION_ITEM = Pattern.compile("([1-9][0-9]{0,17})#([1-9][0-9]{0,8})");

    private final ScmItemAccess items;
    private final StoredWorkReader stored;
    private final IdentityProviderLookup providers;
    private final IntegrationManifestRegistry manifests;

    /** Work in a source-control repository that the workspace monitors now. */
    private record Monitored(ItemRef item, StoredWork work, ScmManifest manifest, String serverUrl) {
        String subject() {
            return manifest.subject(work.repository().path(), item.kind(), work.number());
        }

        String target() {
            return manifest.kind().path() + ":" + work.repository().nativeId()
                    + manifest.nativeNumber(item.kind(), work.number());
        }
    }

    @Override
    public @Nullable String reviewedHead(String kind, String version, @Nullable String baseVersion) {
        if (baseVersion == null) return null;
        boolean review = ScmItemEvents.PULL_REQUEST_REVIEW.value().equals(kind);
        if (!review
                && !ScmItemEvents.PULL_REQUEST.value().equals(kind)
                && !ScmItemEvents.MERGE_REQUEST.value().equals(kind)) return null;
        try {
            return ScmVersion.parse(new ItemVersion(version, baseVersion))
                    .filter(parsed -> (parsed.reviewCommit() != null) == review)
                    .map(ScmVersion.Parsed::head)
                    .orElse(null);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    @Override
    public Optional<Evidence.Place> place(long workspaceId, long itemId, String version, @Nullable String baseVersion) {
        return monitored(workspaceId, itemId)
                .map(found -> new Evidence.Place(
                        Objects.requireNonNull(found.item().connectionId()),
                        found.manifest().kind().name(),
                        found.serverUrl(),
                        found.subject(),
                        Objects.requireNonNull(found.work().nativeId()),
                        baseVersion,
                        ScmVersion.parse(new ItemVersion(version, baseVersion))
                                .map(ScmVersion.Parsed::head)
                                .orElse(null)));
    }

    @Override
    public Optional<Work> work(long workspaceId, long itemId) {
        return monitored(workspaceId, itemId).map(found -> {
            var item = found.item();
            var author = found.work().author();
            return new Work(
                    Objects.requireNonNull(item.connectionId()),
                    found.target(),
                    found.serverUrl(),
                    found.work().repository().path(),
                    item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                            ? items.parent(item, ScmItemEvents.PULL_REQUEST).itemId()
                            : item.itemId(),
                    author == null ? null : author.getId(),
                    found.work().createdAt());
        });
    }

    @Override
    public Optional<ActionTargets.Address> address(long workspaceId, long itemId) {
        return monitored(workspaceId, itemId)
                .filter(found -> found.item().kind().isChange())
                .map(found -> new ActionTargets.Address(
                        found.manifest().kind(),
                        Objects.requireNonNull(found.item().connectionId()),
                        found.item().kind().value(),
                        found.work().repository().nativeId() + "#"
                                + found.work().number()));
    }

    @Override
    public Optional<ActionTargets.Located> locate(long workspaceId, long connectionId, String kind, String item) {
        var key = ACTION_ITEM.matcher(item);
        if (!key.matches()) return Optional.empty();
        var change = ScmItemEvents.CHANGES.stream()
                .filter(k -> k.isChange() && k.value().equals(kind))
                .findFirst()
                .orElse(null);
        if (change == null) return Optional.empty();
        long nativeId = Long.parseLong(key.group(1));
        int number = Integer.parseInt(key.group(2));
        return stored.monitored(workspaceId).stream()
                .filter(row ->
                        row.connectionId() == connectionId && row.repository().nativeId() == nativeId)
                .findFirst()
                .flatMap(row -> stored.numbered(row.repository().id(), change, number))
                .flatMap(id -> items.findOnConnection(workspaceId, connectionId, change, id))
                .flatMap(this::monitored)
                .map(found -> new ActionTargets.Located(
                        found.item().itemId(),
                        found.serverUrl(),
                        found.subject(),
                        Objects.requireNonNull(found.work().nativeId())));
    }

    private Optional<Monitored> monitored(long workspaceId, long itemId) {
        return items.find(workspaceId, itemId).flatMap(this::monitored);
    }

    private Optional<Monitored> monitored(ItemRef item) {
        var work = stored(item).filter(found -> found.deletedAt() == null).orElse(null);
        Long connection = item.connectionId();
        if (work == null
                || connection == null
                || !stored.monitors(
                        item.workspaceId(), connection, work.repository().id(), true)) return Optional.empty();
        return providers.findById(work.repository().serverId()).flatMap(instance -> {
            var provider = IntegrationKind.of(instance.type());
            if (provider == null || !provider.name().equals(item.sourceTool())) return Optional.empty();
            return ScmManifest.find(manifests, provider)
                    .map(manifest -> new Monitored(item, work, manifest, instance.serverUrl()));
        });
    }

    private Optional<StoredWork> stored(ItemRef item) {
        Long sourceId = items.selectedRow(item).orElse(null);
        if (sourceId == null) return Optional.empty();
        if (item.kind().isIssue()) return stored.issue(sourceId).map(StoredIssue::work);
        if (item.kind().isChange()) return stored.change(sourceId).map(StoredChange::work);
        if (item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)) {
            var parent = items.findParent(item, ScmItemEvents.PULL_REQUEST).orElse(null);
            if (parent == null) return Optional.empty();
            return stored.review(sourceId)
                    .filter(review -> items.rowId(parent) == review.changeId())
                    .flatMap(review -> stored.change(review.changeId()))
                    .map(StoredChange::work);
        }
        return Optional.empty();
    }
}
