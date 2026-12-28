package de.tum.cit.aet.hephaestus.practices.version;

import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

public final class BundledWorkflowCheck {
    private final WorkflowFiles packages;

    public BundledWorkflowCheck(JsonMapper mapper) {
        packages = new WorkflowFiles(mapper);
    }

    public void check(String slug, CatalogPracticeDocument document, Map<String, String> files) {
        var manifest = packages.check(files).manifest();
        var definition = document.definition();
        var part = manifest.practices().get(slug);
        if (part == null || manifest.practices().size() != 1)
            throw new IllegalArgumentException("The package must name just this practice.");
        if (!manifest.name().equals(definition.name()))
            throw new IllegalArgumentException("The practice and package names differ.");
        if (!part.itemKind().equals(document.kind()))
            throw new IllegalArgumentException("The practice and package item kinds differ.");
    }
}
