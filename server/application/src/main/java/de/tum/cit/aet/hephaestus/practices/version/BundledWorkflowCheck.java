package de.tum.cit.aet.hephaestus.practices.version;

import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

public final class BundledWorkflowCheck {
    private final WorkflowFiles packages;

    public BundledWorkflowCheck(JsonMapper mapper) {
        packages = new WorkflowFiles(mapper);
    }

    public void check(Map<String, String> files, Map<String, Map<String, String>> workflows) {
        packages.check(files, name -> name.equals("default") ? null : workflows.getOrDefault(name, Map.of()));
    }
}
