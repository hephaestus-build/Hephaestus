package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.jackson;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHOrganization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHUser;

/**
 * Jackson mixin for GitHub GraphQL RepositoryOwner interface.
 * <p>
 * Configures polymorphic deserialization for RepositoryOwner types using the __typename field.
 * A RepositoryOwner can be either an Organization or a User.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.PROPERTY,
        property = "__typename",
        visible = true,
        defaultImpl = GHUser.class)
@JsonSubTypes({
    @JsonSubTypes.Type(value = GHOrganization.class, name = "Organization"),
    @JsonSubTypes.Type(value = GHUser.class, name = "User"),
})
public abstract class GitHubRepositoryOwnerMixin {}
