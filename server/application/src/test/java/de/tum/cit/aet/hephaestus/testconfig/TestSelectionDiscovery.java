package de.tum.cit.aet.hephaestus.testconfig;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.platform.engine.discovery.ClassSelector;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.TagFilter;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherConfig;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Finds the tests that each Gradle test task selects, and runs none. The {@code testSelections} task writes the first
 * file from the test tasks themselves; {@code scripts/verify-server-test-selection.ts} compares the second.
 */
final class TestSelectionDiscovery {

    private TestSelectionDiscovery() {}

    /** The class files that a task scans, and the tag expressions that it passes to JUnit. */
    record Selection(List<String> classes, List<String> includeTags, List<String> excludeTags) {}

    public static void main(String[] args) throws Exception {
        var json = JsonMapper.builder().build();
        Map<String, Selection> selections = json.readValue(Path.of(args[0]).toFile(), new TypeReference<>() {});
        // The listeners of the test run open recordings and scan logs, and nothing runs here.
        var launcher = LauncherFactory.create(LauncherConfig.builder()
                .enableLauncherSessionListenerAutoRegistration(false)
                .enableTestExecutionListenerAutoRegistration(false)
                .build());
        var found = new LinkedHashMap<String, List<String>>();
        for (var selection : selections.entrySet())
            found.put(selection.getKey(), discover(launcher, selection.getValue()));
        json.writeValue(Path.of(args[1]).toFile(), found);
    }

    private static List<String> discover(Launcher launcher, Selection selection) throws ClassNotFoundException {
        List<ClassSelector> classes = new ArrayList<>();
        for (var name : selection.classes())
            classes.add(DiscoverySelectors.selectClass(
                    Class.forName(name, false, TestSelectionDiscovery.class.getClassLoader())));
        var request = LauncherDiscoveryRequestBuilder.request().selectors(classes);
        // As Gradle does: JUnit reads an empty list of included tags as "none".
        if (!selection.includeTags().isEmpty()) request.filters(TagFilter.includeTags(selection.includeTags()));
        if (!selection.excludeTags().isEmpty()) request.filters(TagFilter.excludeTags(selection.excludeTags()));
        var plan = launcher.discover(request.build());
        List<String> tests = new ArrayList<>();
        for (var engine : plan.getRoots()) collect(plan, engine, tests);
        return tests;
    }

    /** A leaf is a test, or a parameterized method or class, whose cases exist only in a run. */
    private static void collect(TestPlan plan, TestIdentifier parent, List<String> tests) {
        for (var child : plan.getChildren(parent)) {
            if (plan.getChildren(child).isEmpty()) tests.add(child.getUniqueId());
            else collect(plan, child, tests);
        }
    }
}
