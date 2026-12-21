package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class WorkPlaceFixtures {
    private WorkPlaceFixtures() {}

    static final JsonMapper MAPPER = new JsonMapper();
    private static final Instant SEALED = Instant.parse("2026-11-26T12:00:00Z");

    record Basis(
            Map<String, byte[]> inputs,
            JsonNode admission,
            @Nullable JsonNode history,
            Set<CopyCapability> capabilities) {}

    static Basis pullRequest() throws IOException {
        Path scenario = Path.of("src/test/resources/agent/golden-prompts/composition-turns/pull-request");
        var capabilities = Set.of(
                CopyCapability.SUMMARY,
                CopyCapability.LINE_NOTE,
                CopyCapability.PRACTICE_PAGE,
                CopyCapability.CONVERSATION);
        Path history = scenario.resolve("public-history.json");
        return new Basis(
                workspace(scenario.resolve("workspace")),
                MAPPER.readTree(Files.readAllBytes(scenario.resolve("admission.json"))),
                Files.exists(history) ? MAPPER.readTree(Files.readAllBytes(history)) : null,
                capabilities);
    }

    private static Map<String, byte[]> workspace(Path root) throws IOException {
        var files = new TreeMap<String, byte[]>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path file : walk.filter(Files::isRegularFile).toList())
                files.put(root.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
        }
        return files;
    }
    /** The scope of a fixture, built as the seal builds it: every practice of the index is assigned. */
    static WorkPlaceHandoff handoff(Map<String, byte[]> inputs, JsonNode admission, List<String> forms) {
        var scoped = WorkPlaceScope.of(sealed(inputs, admission, forms)).orElseThrow();
        return WorkPlaceScope.read(scoped.payload(), scoped.digest());
    }

    static WorkPlaceScope.Sealed sealed(Map<String, byte[]> inputs, JsonNode admission, List<String> forms) {
        var basis = new TreeMap<>(inputs);
        basis.remove(SandboxLayout.FEEDBACK_COMPOSITION_PATH);
        var results = new ArrayList<JsonNode>();
        admission.path("admitted").forEach(results::add);
        var captured = new ArrayList<String>();
        MAPPER.readTree(basis.get(SandboxLayout.MANIFEST_PATH))
                .path("sources")
                .forEach(source -> captured.add(source.path("kind").asString()));
        var assigned = new ArrayList<String>();
        byte[] practices = basis.get(ComposerFiles.PRACTICE_INDEX);
        if (practices != null)
            MAPPER.readTree(practices)
                    .forEach(practice -> assigned.add(practice.path("slug").asString()));
        return new WorkPlaceScope.Sealed(
                basis,
                results,
                Set.copyOf(captured),
                assigned,
                forms,
                new WorkPlaceScope.Copy(UUID.nameUUIDFromBytes("root".getBytes(StandardCharsets.UTF_8)), 0),
                Map.of(),
                Map.of(),
                SEALED,
                SEALED.plus(Duration.ofDays(1)));
    }
}
