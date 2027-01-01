package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.FragmentMergingDocumentSource;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubGraphQlModel;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHActor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueTimelineItemsConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestTimelineItemsConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryOwner;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRequestedReviewer;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusCheckRollupContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson.GitHubActorMixin;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson.GitHubIssueMixin;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson.GitHubIssueTimelineItemMixin;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson.GitHubPullRequestMixin;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson.GitHubPullRequestTimelineItemMixin;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson.GitHubRepositoryOwnerMixin;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson.GitHubRequestedReviewerMixin;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson.GitHubStatusCheckRollupContextMixin;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.graphql.support.DocumentSource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The documents and types that Work reads GitHub's GraphQL API with. */
@Component
public class GitHubGraphQlConfig implements GitHubGraphQlModel {
    // A request carries only the shared fragments that it uses, because GraphQL refuses one without a use.
    private final FragmentMergingDocumentSource documents = new FragmentMergingDocumentSource(
            List.of(
                    new ClassPathResource("graphql/github/operations/"),
                    new ClassPathResource("graphql/github/fragments/")),
            List.of(".graphql", ".gql"),
            List.<Resource>of(
                    new ClassPathResource(GitHubGraphQlFragments.ACTOR_FRAGMENTS_RESOURCE),
                    new ClassPathResource(GitHubGraphQlFragments.COMMIT_ENRICHMENT_FIELDS_RESOURCE)));

    private final JsonMapper mapper;

    public GitHubGraphQlConfig(JsonMapper baseObjectMapper) {
        this.mapper = gitHubGraphQlObjectMapper(baseObjectMapper);
    }

    @Override
    public DocumentSource documents() {
        return documents;
    }

    @Override
    public JsonMapper mapper() {
        return mapper;
    }

    /**
     * Builds the mapper every GitHub GraphQL response is decoded with.
     *
     * <p>A test decodes against this real mixin set. Several mixins install
     * {@code @JsonTypeInfo(property = "__typename")} type resolvers that Jackson inherits onto the
     * concrete node types, so whether an operation document decodes at all depends on this exact
     * configuration.
     *
     * @param baseObjectMapper the application-wide mapper to derive from
     * @return the mapper used by the GitHub GraphQL codecs
     */
    public static JsonMapper gitHubGraphQlObjectMapper(JsonMapper baseObjectMapper) {
        // GitHub databaseId values exceed 32-bit int range.
        return baseObjectMapper
                .rebuild()
                .enable(DeserializationFeature.USE_LONG_FOR_INTS)
                .addMixIn(GHActor.class, GitHubActorMixin.class)
                .addMixIn(GHRequestedReviewer.class, GitHubRequestedReviewerMixin.class)
                .addMixIn(GHRepositoryOwner.class, GitHubRepositoryOwnerMixin.class)
                .addMixIn(GHIssue.class, GitHubIssueMixin.class)
                .addMixIn(GHPullRequest.class, GitHubPullRequestMixin.class)
                .addMixIn(GHPullRequestTimelineItemsConnection.class, GitHubPullRequestTimelineItemMixin.class)
                .addMixIn(GHIssueTimelineItemsConnection.class, GitHubIssueTimelineItemMixin.class)
                .addMixIn(GHStatusCheckRollupContext.class, GitHubStatusCheckRollupContextMixin.class)
                .build();
    }
}
