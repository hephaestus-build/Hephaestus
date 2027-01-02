package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
public class SlackManifest implements SourceOperationManifest {
    // Jobs have no discussion. On the server, it needs the shown members of the workspace, and those need the
    // IntegrationManifestRegistry that includes this manifest.
    private final ObjectProvider<ThreadDiscussion> discussion;

    public SlackManifest(ObjectProvider<ThreadDiscussion> discussion) {
        this.discussion = discussion;
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        return ThreadEvents.THREAD.equals(kind) ? Optional.ofNullable(discussion.getIfAvailable()) : Optional.empty();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public List<PlaceKind> placeKinds() {
        return List.of(
                new PlaceKind("WORKSPACE", new Words("workspace", "workspaces"), Set.of()),
                new PlaceKind("CHANNEL", new Words("channel", "channels"), Set.of("WORKSPACE")));
    }

    @Override
    public Map<String, Kind> kinds() {
        return ThreadEvents.KINDS;
    }

    @Override
    public List<ItemKind> listed() {
        return List.of(ThreadEvents.THREAD);
    }

    @Override
    public List<ActivityWord> activityWords() {
        // One count for both: a thread with messages in the period, whoever wrote it and whether it opens the thread or
        // not.
        var counted = new Words("thread with messages", "threads with messages");
        return List.of(
                new ActivityWord("CREATED", Set.of(ThreadEvents.THREAD), "MESSAGE", "started a thread", counted),
                new ActivityWord("REPLIED", Set.of(ThreadEvents.THREAD), "MESSAGE", "replied", counted));
    }

    /**
     * Conversations do get reviewed, but the descriptor lives with the agent module that projects the
     * thread, and the review is triggered by a scheduler reading quiescence, not by any ingested Slack
     * event — there is no vendor provenance here for Slack to claim.
     */
    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(Set.of(ThreadEvents.THREAD), Map.of());
    }
}
