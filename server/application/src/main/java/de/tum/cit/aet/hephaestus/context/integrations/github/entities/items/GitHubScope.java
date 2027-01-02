package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Source;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.support.SqlArrayValue;

public record GitHubScope(long workspaceId, long connectionId, boolean system, Map<Source, Set<Feature>> features)
        implements AccessRule.AccessParameters {
    SqlArrayValue repositories(Feature feature) {
        return new SqlArrayValue(
                "bigint",
                features.entrySet().stream()
                        .filter(entry -> entry.getKey().connectionId() == connectionId
                                && entry.getValue().contains(feature)
                                && (feature != Feature.FILES || entry.getValue().contains(Feature.CHANGES)))
                        .map(entry -> entry.getKey().repositoryId())
                        .toArray());
    }
}
