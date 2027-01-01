package de.tum.cit.aet.hephaestus.work.integrations.outline.identity;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineAuthors {
    private final Outline connections;
    private final GitProviderRegistry providers;
    private final Removals removals;

    /** The Outline instance of a connection: its identity provider and its team. */
    private record Instance(long providerId, @Nullable String team) {
        PersonIdentity identity(String subject) {
            return new PersonIdentity(providerId, subject, team);
        }
    }

    /**
     * Admits the people of a document in the transaction that writes it. It holds the person-data write fence
     * for every subject: the creator, the last editor and each collaborator. A subject under an erasure restriction
     * loses its fields. The title and body are the team's work and stay.
     */
    public void admitAuthors(OutlineDocument document) {
        Set<String> subjects = subjects(
                document.getCreatedBySubject(), document.getUpdatedBySubject(), document.getCollaboratorSubjects());
        if (subjects.isEmpty()) return;
        Instance instance = instance(document.getWorkspaceId(), document.getConnectionId());
        // The whole ordered lock set first, as a later single hold cannot invert the order.
        if (removals.holdForWrite(subjects.stream().map(instance::identity).toList())) return;
        Set<String> refused = new LinkedHashSet<>();
        for (String subject : subjects) {
            if (!removals.holdForWrite(List.of(instance.identity(subject)))) refused.add(subject);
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
        document.getCollaboratorSubjects().removeAll(refused);
    }

    private static Set<String> subjects(
            @Nullable String creator, @Nullable String editor, Collection<String> collaborators) {
        Set<String> subjects = new LinkedHashSet<>();
        if (creator != null && !creator.isBlank()) subjects.add(creator);
        if (editor != null && !editor.isBlank()) subjects.add(editor);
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
        var connection = connections.recorded(workspaceId, connectionId).orElseThrow();
        String serverUrl = connection.serverUrl();
        if (serverUrl == null || serverUrl.isBlank())
            throw new IllegalArgumentException("Outline server URL is required");
        return new Endpoint(serverUrl, connection.teamId());
    }
}
