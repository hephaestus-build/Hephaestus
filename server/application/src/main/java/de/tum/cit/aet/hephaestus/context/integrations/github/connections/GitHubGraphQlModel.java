package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import org.springframework.graphql.support.DocumentSource;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.json.JsonMapper;

/**
 * The documents that the GraphQL client of {@link GitHubCalls} sends by name, and the types that it reads the answers
 * into. The module that knows what they mean gives them.
 */
@NamedInterface(name = "spi", propagate = false)
public interface GitHubGraphQlModel {
    DocumentSource documents();

    JsonMapper mapper();
}
