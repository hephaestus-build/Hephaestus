package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository.DocumentAccess;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** A document share can admit a guest or a reader outside a private collection. Neither grants collection access. */
public final class OutlineDocumentUsers {
    private OutlineDocumentUsers() {}

    public static Optional<DocumentUser> verified(OutlineContent client, Access grant, DocumentAccess access) {
        // A move into a private collection must not inherit the previous collection's default permission.
        var answer = client.text(grant, OutlineContent.Part.READABLE_DOCUMENT, access.document(), Mode.DELIVERY);
        if (!(answer instanceof OutlineContent.Document document)
                || !access.document().equals(document.id())
                || !access.collection().equals(document.collectionId())
                || document.publishedAt() == null
                || document.deletedAt() != null
                || !Long.valueOf(access.revision()).equals(document.number())) return Optional.empty();
        if (!(client.catalog(grant, Mode.DELIVERY) instanceof OutlineContent.Entries entries)) return Optional.empty();
        var collection = entries.entries().stream()
                .filter(entry -> access.collection().equals(entry.id()))
                .findFirst()
                .orElse(null);
        if (collection == null || collection.archivedAt() != null || collection.deletedAt() != null)
            return Optional.empty();
        var groups = new HashMap<String, Optional<List<String>>>();
        var members = OutlineMembershipSync.list(client, grant, access.collection(), Mode.DELIVERY, groups);
        if (members.isEmpty()) return Optional.empty();
        return list(
                        client,
                        grant,
                        Mode.DELIVERY,
                        access.document(),
                        access.userId(),
                        collection.permission(),
                        members.get().subjects(),
                        groups)
                .filter(users -> users.size() == 1 && users.getFirst().id().equals(access.userId()))
                .map(List::getFirst);
    }

    static Optional<List<DocumentUser>> list(
            OutlineContent client,
            Access grant,
            Mode mode,
            String document,
            @Nullable String userId,
            @Nullable String defaultPermission,
            Set<String> collectionUsers,
            Map<String, Optional<List<String>>> groups) {
        var users = client.listDocumentUsers(grant, document, userId, mode);
        var unexplained = new HashSet<String>();
        for (var user : users) {
            if ((defaultPermission == null || user.guest()) && !collectionUsers.contains(user.id()))
                unexplained.add(user.id());
        }
        if (unexplained.isEmpty()) return Optional.of(users);

        // documents.memberships requires update permission. Only ask when the collection cannot explain a read.
        var memberships = client.listDocumentMemberships(grant, document, mode);
        memberships.people().forEach(person -> unexplained.remove(person.subject()));
        for (var group : memberships.groups()) {
            var members = groups.computeIfAbsent(group.id(), id -> client.groupMembers(grant, id, mode));
            if (members.isEmpty()) return Optional.empty();
            unexplained.removeAll(members.get());
        }
        return unexplained.isEmpty() ? Optional.of(users) : Optional.empty();
    }
}
