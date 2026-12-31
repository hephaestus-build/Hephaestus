package de.tum.cit.aet.hephaestus.work.integrations.slack.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.work.spi.WorkType;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Per-kind capability declaration for Slack. */
@Component
public class SlackManifest implements SourceOperationManifest {
    private final @Nullable ThreadDiscussion discussion;

    public SlackManifest(@Nullable ThreadDiscussion discussion) {
        this.discussion = discussion;
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        return ThreadEvents.THREAD.equals(kind) ? Optional.ofNullable(discussion) : Optional.empty();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public List<PlaceKind> placeKinds() {
        return List.of(
                new PlaceKind("WORKSPACE", new ItemDescriptor.Words("workspace", "workspaces"), Set.of()),
                new PlaceKind("CHANNEL", new ItemDescriptor.Words("channel", "channels"), Set.of("WORKSPACE")));
    }

    @Override
    public List<WorkType> workTypes() {
        return List.of(new WorkType("thread", ThreadEvents.THREAD));
    }

    @Override
    public List<ActivityWord> activityWords() {
        return List.of(
                new ActivityWord(
                        "CREATED",
                        ThreadEvents.THREAD,
                        "started a thread",
                        new ItemDescriptor.Words("thread", "threads")),
                new ActivityWord(
                        "REPLIED", ThreadEvents.THREAD, "replied", new ItemDescriptor.Words("reply", "replies")));
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(Capability.WEBHOOK_INGEST, Capability.MESSAGING),
                Map.of(
                        Capability.TOKEN_REFRESH,
                        "The Slack app uses a token that does not expire.",
                        Capability.FEEDBACK_DELIVERY,
                        "Hephaestus posts no feedback in a thread that it reviewed.",
                        Capability.INLINE_FEEDBACK,
                        "A Slack message has no lines to comment on."));
    }

    /**
     * Conversations do get reviewed, but the descriptor lives with the agent module that projects the
     * thread, and the review is triggered by a scheduler reading quiescence, not by any ingested Slack
     * event — there is no vendor provenance here for Slack to claim.
     */
    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(Set.of(ThreadEvents.THREAD), Map.of(), Map.of());
    }
}
