package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHClosedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueTimelineItems;
import java.util.List;

/** Jackson mixin for the timeline events of an issue that the queries ask for. */
public abstract class GitHubIssueTimelineItemMixin {
    // A concrete comment or commit outside timelineItems has no type discriminator.
    @JsonTypeInfo(
            use = JsonTypeInfo.Id.NAME,
            include = JsonTypeInfo.As.PROPERTY,
            property = "__typename",
            visible = true)
    @JsonSubTypes({
        @JsonSubTypes.Type(value = GHClosedEvent.class, name = "ClosedEvent"),
    })
    abstract List<GHIssueTimelineItems> getNodes();
}
