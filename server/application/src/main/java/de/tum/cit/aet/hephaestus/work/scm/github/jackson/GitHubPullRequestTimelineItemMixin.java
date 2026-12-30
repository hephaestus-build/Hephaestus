package de.tum.cit.aet.hephaestus.work.scm.github.jackson;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHClosedEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHReviewRequestedEvent;

/** Jackson mixin for the timeline events of a pull request that the queries ask for. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "__typename", visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = GHClosedEvent.class, name = "ClosedEvent"),
    @JsonSubTypes.Type(value = GHReviewRequestedEvent.class, name = "ReviewRequestedEvent"),
})
public abstract class GitHubPullRequestTimelineItemMixin {}
