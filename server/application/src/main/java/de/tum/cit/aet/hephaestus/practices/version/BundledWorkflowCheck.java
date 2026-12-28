package de.tum.cit.aet.hephaestus.practices.version;

import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

public final class BundledWorkflowCheck {
    private final WorkflowFiles packages;

    public BundledWorkflowCheck(JsonMapper mapper) {
        packages = new WorkflowFiles(mapper);
    }

    public void check(String slug, CatalogPracticeDocument document, Map<String, String> files) {
        packages.check(files);
    }
}
