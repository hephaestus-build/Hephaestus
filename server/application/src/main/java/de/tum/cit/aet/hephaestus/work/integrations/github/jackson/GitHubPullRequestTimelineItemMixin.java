package de.tum.cit.aet.hephaestus.work.integrations.github.jackson;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHClosedEvent;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestTimelineItems;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHReviewRequestedEvent;
import java.util.List;

/** Jackson mixin for the timeline events of a pull request that the queries ask for. */
public abstract class GitHubPullRequestTimelineItemMixin {
    // A concrete comment or commit outside timelineItems has no type discriminator.
    @JsonTypeInfo(
            use = JsonTypeInfo.Id.NAME,
            include = JsonTypeInfo.As.PROPERTY,
            property = "__typename",
            visible = true)
    @JsonSubTypes({
        @JsonSubTypes.Type(value = GHClosedEvent.class, name = "ClosedEvent"),
        @JsonSubTypes.Type(value = GHReviewRequestedEvent.class, name = "ReviewRequestedEvent"),
    })
    abstract List<GHPullRequestTimelineItems> getNodes();
}
