package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.springframework.data.spel.spi.EvaluationContextExtension;
import org.springframework.stereotype.Component;

/** A single query can read several tools. Bind the tools that declare each permission as query parameters. */
@Component
class ScmQueryRules implements EvaluationContextExtension {
    private final Map<String, Object> properties;

    ScmQueryRules(List<ScmManifest> manifests) {
        properties = Map.of(
                "repositoryWideTools", names(manifests, ScmManifest::repositoryGrantCoversAllFeatures),
                "standaloneCommentTools", names(manifests, ScmManifest::publishesStandaloneComments));
    }

    private static List<String> names(List<ScmManifest> manifests, Predicate<ScmManifest> rule) {
        return manifests.stream()
                .filter(rule)
                .map(manifest -> manifest.kind().name())
                .toList();
    }

    @Override
    public String getExtensionId() {
        return "scmRules";
    }

    @Override
    public Map<String, Object> getProperties() {
        return properties;
    }
}
