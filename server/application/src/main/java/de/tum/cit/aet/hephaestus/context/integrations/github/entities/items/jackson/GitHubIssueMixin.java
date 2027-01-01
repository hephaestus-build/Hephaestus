package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson;

import com.fasterxml.jackson.annotation.JsonAlias;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueState;

/**
 * Jackson mixin for GitHub GraphQL Issue type.
 * <p>
 * Maps the aliased "issueState" field back to the "state" property.
 * This is needed because GraphQL queries use aliases to avoid field conflicts
 * when Issue.state (IssueState!) and PullRequest.state (PullRequestState!)
 * are queried in the same fragment.
 */
public abstract class GitHubIssueMixin {

    @JsonAlias("issueState")
    abstract GHIssueState getState();
}
