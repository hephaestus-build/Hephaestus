package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.LinkedAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader.Query;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Server;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders.Reader;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Window;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** What one reader can read of each connected Outline, and the activity in it. Its caller holds the transaction. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineAccess {
    static final int EVERYTHING = Integer.MAX_VALUE;

    private final Outline sources;
    private final OutlineReaders viewers;
    private final OutlineWorkRepository documents;

    record Access(Server server, Reader reader, Origin origin) {
        ItemRef item(Occurrence row) {
            return new ItemRef(server.workspaceId(), row.itemId(), DocumentEvents.DOCUMENT, server.connectionId());
        }
    }

    /** Resolve each subject once for a page. An author without a link has a key local to this connection. */
    record Authors(Origin origin, Map<String, LinkedAccount> links) {
        static String id(Origin origin, String subject, @Nullable LinkedAccount link) {
            return link == null
                    ? "author:" + CanonicalDigest.sha256Hex(origin.sourceKey() + ":" + subject)
                    : GitProviderRegistry.linkReferenceId(link.identityId());
        }

        String id(String subject) {
            return id(origin, subject, links.get(subject));
        }

        Visible reference(String subject, @Nullable String name) {
            return origin.person(id(subject), null, name, null);
        }

        @Nullable
        Visible author(Occurrence row) {
            var id = row.creator();
            return id == null || id.isBlank() ? null : reference(id, row.creatorName());
        }

        List<SourceOccurrenceDTO> history(List<Occurrence> rows) {
            return rows.stream()
                    .map(row -> {
                        var actor = row.actor();
                        return new SourceOccurrenceDTO(
                                row.kind(),
                                row.occurred(),
                                actor == null ? null : reference(actor, row.actorName()),
                                null);
                    })
                    .toList();
        }
    }

    Authors authors(Access access, Stream<Occurrence> rows) {
        var subjects = rows.flatMap(row -> Stream.of(row.creator(), row.actor()))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return new Authors(access.origin(), viewers.links(access.server(), subjects));
    }

    List<Access> of(long workspace, long account, @Nullable String source) {
        return servers(workspace)
                .filter(server ->
                        source == null || Long.toString(server.connectionId()).equals(source))
                .flatMap(server -> granted(workspace, account, server).stream())
                .toList();
    }

    Stream<Server> servers(long workspace) {
        return sources.active(workspace).stream().filter(server -> server.origin() != null);
    }

    Optional<Access> granted(long workspace, long account, Server server) {
        return viewers.viewer(workspace, account, server).map(reader -> new Access(server, reader, origin(server)));
    }

    static Origin origin(Server server) {
        return Origin.connection(server.connectionId(), IntegrationKind.OUTLINE, server.serverUrl());
    }

    List<Occurrence> rows(Access access, long item, int items) {
        var server = access.server();
        var allowed = viewers.permittedSubjects(
                server, documents.subjects(server.workspaceId(), server, access.reader(), item));
        return documents.occurrences(
                server.workspaceId(),
                server,
                access.reader(),
                item,
                allowed.toArray(String[]::new),
                new Window(null, null, false, null, 0, items, List.of()));
    }

    List<Occurrence> rows(Access access, long item, @Nullable Query query) {
        if (query == null) return rows(access, item, 1);
        var server = access.server();
        var reader = access.reader();
        var subjects = documents.subjects(server.workspaceId(), server, reader, item);
        var allowed = viewers.permittedSubjects(server, subjects);
        var team = query.team();
        var selected = team == null
                ? List.<String>of()
                : List.copyOf(viewers.teamSubjects(server, allowed, team.accountIds()));
        if (team != null && selected.isEmpty()) return List.of();
        var before = query.before();
        var window = new Window(
                query.range().from(),
                query.range().to(),
                query.own(),
                before == null ? null : before.at(),
                before == null ? 0 : before.itemId(),
                query.limit(),
                selected);
        return documents.occurrences(
                server.workspaceId(), server, reader, item, allowed.toArray(String[]::new), window);
    }

    Map<Long, List<Occurrence>> occurrences(Access access) {
        return rows(access, 0, EVERYTHING).stream()
                .collect(Collectors.groupingBy(Occurrence::itemId, LinkedHashMap::new, Collectors.toList()));
    }

    List<Comment> comments(Access access, Occurrence first) {
        var server = access.server();
        var rows = documents.comments(server.workspaceId(), server, access.reader(), first.itemId(), first);
        if (rows.isEmpty()) return List.of();
        var subjects = rows.stream()
                .flatMap(c -> Stream.of(c.author(), c.resolver()))
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        var permitted = viewers.permittedSubjects(server, subjects);
        var visible = rows.stream()
                .filter(c ->
                        permitted.contains(c.author()) && (c.resolver() == null || permitted.contains(c.resolver())))
                .toList();
        var roots = visible.stream()
                .filter(c -> c.parent() == null)
                .map(Comment::id)
                .collect(Collectors.toSet());
        return visible.stream()
                .filter(c -> c.parent() == null || roots.contains(c.parent()))
                .toList();
    }
}
