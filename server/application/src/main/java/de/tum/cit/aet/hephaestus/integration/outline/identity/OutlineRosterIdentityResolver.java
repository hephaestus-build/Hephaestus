package de.tum.cit.aet.hephaestus.integration.outline.identity;

import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.workspace.spi.MembershipRoster;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineRosterIdentityResolver {
    private final ConnectionService connections;
    private final GitProviderRegistry providers;
    private final PeopleRegistry people;
    private final MembershipRoster memberships;
    private final PersonDataWriteFence fence;
    private final PersonProcessingSuppression suppression;

    public OutlineRosterIdentityResolver(
            ConnectionService connections,
            GitProviderRegistry providers,
            PeopleRegistry people,
            MembershipRoster memberships,
            PersonDataWriteFence fence,
            PersonProcessingSuppression suppression) {
        this.connections = connections;
        this.providers = providers;
        this.people = people;
        this.memberships = memberships;
        this.fence = fence;
        this.suppression = suppression;
    }

    /** The Outline instance of a connection: its identity provider and its team. */
    private record Instance(long providerId, @Nullable String team) {
        PersonIdentity identity(String subject) {
            return new PersonIdentity(providerId, subject, team);
        }
    }

    /**
     * Admits the people of a document in the transaction that writes it. It holds the person-data write fence
     * for every subject: the creator, the last editor and each collaborator. A subject under an erasure restriction
     * loses its fields, and the document loses the words that the erasure removed with them: the title, slug, body and
     * hash. The row stays as a structural marker.
     */
    public void admitAuthors(OutlineDocument document) {
        Set<String> subjects = subjects(
                document.getCreatedBySubject(), document.getUpdatedBySubject(), document.getCollaboratorSubjects());
        if (subjects.isEmpty()) return;
        Instance instance = instance(document.getWorkspaceId(), document.getConnectionId());
        // The whole ordered lock set first, as a later single hold cannot invert the order.
        if (fence.holdForWrite(subjects.stream().map(instance::identity).toList())) return;
        Set<String> refused = new LinkedHashSet<>();
        for (String subject : subjects) {
            if (!fence.holdForWrite(List.of(instance.identity(subject)))) refused.add(subject);
        }
        String creator = document.getCreatedBySubject();
        if (creator != null && refused.contains(creator)) {
            document.setCreatedBySubject(null);
            document.setCreatedByName(null);
        }
        String editor = document.getUpdatedBySubject();
        if (editor != null && refused.contains(editor)) {
            document.setUpdatedBySubject(null);
            document.setUpdatedByName(null);
        }
        List<String> collaborators = document.getCollaboratorSubjects();
        if (collaborators != null) {
            List<String> kept = collaborators.stream()
                    .filter(subject -> !refused.contains(subject))
                    .toList();
            document.setCollaboratorSubjects(kept.isEmpty() ? null : kept);
        }
        document.setTitle(null);
        document.setSlug(null);
        document.setBodyMarkdown(null);
        document.setContentHash(null);
    }

    /**
     * Whether a person of a listed document is under an erasure restriction, so the sync need not export its body. It
     * takes no lock: {@link #admitAuthors} decides in the write transaction.
     */
    public boolean withheld(
            long workspaceId,
            long connectionId,
            @Nullable String creator,
            @Nullable String editor,
            @Nullable Collection<String> collaborators) {
        Set<String> subjects = subjects(creator, editor, collaborators);
        if (subjects.isEmpty()) return false;
        Endpoint endpoint = endpoint(workspaceId, connectionId);
        // A read: an instance with no provider row yet has no restriction either.
        return providers
                .findProviderId("OUTLINE", endpoint.serverUrl())
                .map(providerId -> subjects.stream()
                        .anyMatch(subject -> suppression.isSuppressed(providerId, subject, endpoint.team())))
                .orElse(false);
    }

    private static Set<String> subjects(
            @Nullable String creator, @Nullable String editor, @Nullable Collection<String> collaborators) {
        Set<String> subjects = new LinkedHashSet<>();
        if (creator != null && !creator.isBlank()) subjects.add(creator);
        if (editor != null && !editor.isBlank()) subjects.add(editor);
        if (collaborators != null)
            collaborators.stream().filter(subject -> !subject.isBlank()).forEach(subjects::add);
        return subjects;
    }

    private Instance instance(long workspaceId, long connectionId) {
        Endpoint endpoint = endpoint(workspaceId, connectionId);
        return new Instance(providers.resolveProviderId("OUTLINE", endpoint.serverUrl()), endpoint.team());
    }

    /** The server and team of an Outline connection. */
    private record Endpoint(String serverUrl, @Nullable String team) {}

    private Endpoint endpoint(long workspaceId, long connectionId) {
        var connection = connections.findInWorkspace(workspaceId, connectionId).orElseThrow();
        if (!(connection.getConfig() instanceof ConnectionConfig.OutlineConfig config))
            throw new IllegalArgumentException("Document requires an Outline connection");
        String serverUrl = config.serverUrl();
        if (serverUrl == null || serverUrl.isBlank())
            throw new IllegalArgumentException("Outline server URL is required");
        return new Endpoint(serverUrl, connection.getInstanceKey());
    }

    public void recordAuthors(OutlineDocument document) {
        Instance instance = instance(document.getWorkspaceId(), document.getConnectionId());
        Map<String, String> authors = new LinkedHashMap<>();
        add(authors, document.getCreatedBySubject(), document.getCreatedByName());
        add(authors, document.getUpdatedBySubject(), document.getUpdatedByName());
        authors.forEach((subject, name) -> {
            long accountId = people.ensureHuman(instance.identity(subject), name);
            memberships.ensureMember(document.getWorkspaceId(), accountId);
        });
    }

    private static void add(Map<String, String> authors, @Nullable String subject, @Nullable String name) {
        if (subject != null && !subject.isBlank() && name != null && !name.isBlank())
            authors.putIfAbsent(subject, name);
    }
}
