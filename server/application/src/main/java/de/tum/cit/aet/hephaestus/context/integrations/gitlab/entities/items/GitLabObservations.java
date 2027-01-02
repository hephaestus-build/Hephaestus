package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor.StoredVersion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class GitLabObservations implements Integration.Listen<GitLabObservations.Change> {
    public sealed interface Change permits Merge, Message {}

    record Merge(long item, Actor actor, StoredVersion version, GitLabMergeRequestEventDTO payload) implements Change {}

    record Message(
            long item,
            Kind kind,
            String state,
            ProviderVersion version,
            String thread,
            String message,
            Optional<String> parent,
            Actor actor,
            long author,
            Optional<Instant> at,
            Address address,
            ItemParts.Address messageAddress)
            implements Change {}

    @Override
    public Set<Kind> reports() {
        return Set.of(Kind.OPENED, Kind.VERSION, Kind.STATE, Kind.MESSAGE_ADDED, Kind.MESSAGE_EDITED);
    }

    @Override
    public List<Observation> translate(Change verified) {
        if (verified instanceof Message note) {
            return List.of(new Observation(
                    note.kind(),
                    Long.toString(note.item()),
                    note.state(),
                    Optional.of(note.version()),
                    Optional.of(note.thread()),
                    Optional.of(new MessageId(note.message())),
                    note.parent().map(MessageId::new),
                    note.actor(),
                    Optional.of(Long.toString(note.author())),
                    note.at(),
                    note.address(),
                    Optional.of(note.messageAddress())));
        }
        var change = (Merge) verified;
        var payload = change.payload();
        var attributes = payload.objectAttributes();
        var version = change.version();
        if (attributes == null
                || attributes.lastCommit() == null
                || version.head() == null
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
        return List.of(new Observation(
                kind,
                Long.toString(change.item()),
                state,
                Optional.of(new ProviderVersion(version.head())),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                change.actor(),
                Optional.of(Long.toString(attributes.authorId())),
                Optional.ofNullable(BaseGitLabProcessor.parseGitLabTimestamp(
                        switch (payload.actionType()) {
                            case OPEN -> attributes.createdAt();
                            case CLOSE -> attributes.closedAt();
                            case MERGE -> attributes.mergedAt();
                            default -> null;
                        })),
                Address.SHARED));
    }
}
