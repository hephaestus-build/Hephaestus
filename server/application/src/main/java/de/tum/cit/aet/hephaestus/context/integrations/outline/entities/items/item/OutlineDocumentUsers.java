package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.CollectionAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.DocumentUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent.Mode;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository.DocumentAccess;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** A document share can admit a guest or a reader outside a private collection. Neither grants collection access. */
public final class OutlineDocumentUsers {
    private OutlineDocumentUsers() {}

    /** What Outline listed for one collection: complete, and with each person that it names. */
    public record Memberships(CollectionAccess access, Map<String, List<String>> groupMembers) {
        public Set<String> subjects() {
            var subjects = new LinkedHashSet<String>();
            access.people().forEach(person -> subjects.add(person.subject()));
            groupMembers.values().forEach(subjects::addAll);
            return subjects;
        }
    }

    /**
     * Asks Outline outside a transaction. {@code groups} keeps the members of a group for the other collections of the
     * pass. One list that Outline refused or did not complete gives no answer, and the stored list stays as it is.
     */
    public static Optional<Memberships> collection(
            OutlineContent content,
            Access grant,
            String collectionId,
            Mode mode,
            Map<String, Optional<List<String>>> groups) {
        var access = content.collectionAccess(grant, collectionId, mode).orElse(null);
        if (access == null) return Optional.empty();
        var members = new LinkedHashMap<String, List<String>>();
        for (var group : access.groups()) {
            var listed = groups.computeIfAbsent(group.id(), id -> content.groupMembers(grant, id, mode));
            if (listed.isEmpty()) return Optional.empty();
            members.put(group.id(), listed.get());
        }
        return Optional.of(new Memberships(access, members));
    }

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
        var members = collection(client, grant, access.collection(), Mode.DELIVERY, groups);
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

    public static Optional<List<DocumentUser>> list(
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
