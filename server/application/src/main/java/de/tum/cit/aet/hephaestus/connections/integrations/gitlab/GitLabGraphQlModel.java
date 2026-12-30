package de.tum.cit.aet.hephaestus.connections.integrations.gitlab;

import org.springframework.graphql.support.DocumentSource;
import org.springframework.modulith.NamedInterface;

/**
 * The documents that the GraphQL client of {@link GitLabCalls} sends by name. The module that knows what they mean gives
 * them.
 */
@NamedInterface(name = "spi", propagate = false)
public interface GitLabGraphQlModel {
    DocumentSource documents();
}
