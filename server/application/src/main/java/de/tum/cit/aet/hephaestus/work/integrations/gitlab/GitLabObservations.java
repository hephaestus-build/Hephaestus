package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Kind;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor.StoredVersion;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.dto.GitLabMergeRequestEventDTO;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class GitLabObservations implements Integration.Listen<GitLabObservations.Change> {
    record Change(long item, Actor actor, StoredVersion version, GitLabMergeRequestEventDTO payload) {}

    @Override
    public Set<Kind> reports() {
        return Set.of(Kind.OPENED, Kind.VERSION, Kind.STATE);
    }

    @Override
    public List<Observation> translate(Change change) {
        var payload = change.payload();
        var attributes = payload.objectAttributes();
        var version = change.version();
        if (attributes == null || attributes.lastCommit() == null || version.head() == null
                || !version.head().equals(attributes.lastCommit().id())
                || !Objects.equals(attributes.id(), version.nativeId())) return List.of();
        var kind = switch (payload.actionType()) {
            case OPEN -> Kind.OPENED;
            case UPDATE -> attributes.oldrev() == null ? Kind.STATE : Kind.VERSION;
            case REOPEN, CLOSE, MERGE -> Kind.STATE;
            default -> null;
        };
        if (kind == null) return List.of();
        var state = attributes.draft() ? "draft" : Objects.requireNonNullElse(attributes.state(), "opened");
        return List.of(new Observation(kind, Long.toString(change.item()), state, Optional.of(version.head()),
                Optional.empty(), Optional.empty(), Optional.empty(), change.actor(),
                Optional.of(Long.toString(attributes.authorId())), Optional.ofNullable(version.updatedAt()), Address.SHARED));
    }
}
