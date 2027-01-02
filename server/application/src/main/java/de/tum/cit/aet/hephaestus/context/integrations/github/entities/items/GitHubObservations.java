package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
public class GitHubObservations implements Integration.Listen<GitHubObservations.Change> {
    public record Change(
            long item,
            EventType type,
            String state,
            ProviderVersion version,
            @Nullable GitHubUserDTO author,
            @Nullable Instant at,
            @Nullable String thread,
            @Nullable String message,
            @Nullable String parent,
            Address address,
            Optional<ItemParts.Address> messageAddress) {}

    @Override
    public List<Observation> translate(Change change) {
        var user = change.author();
        var subject = Optional.ofNullable(user).map(GitHubUserDTO::id).map(String::valueOf);
        var actor = user == null || subject.isEmpty() ? Actor.UNKNOWN : user.bot() ? Actor.BOT : Actor.PERSON;
        return List.of(new Observation(
                change.type(),
                Long.toString(change.item()),
                change.state(),
                Optional.of(change.version()),
                Optional.ofNullable(change.thread()),
                Optional.ofNullable(change.message()).map(MessageId::new),
                Optional.ofNullable(change.parent()).map(MessageId::new),
                actor,
                subject,
                Optional.ofNullable(change.at()),
                change.address(),
                change.messageAddress()));
    }
}
