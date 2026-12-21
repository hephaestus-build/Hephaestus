package de.tum.cit.aet.hephaestus.mentor.composer;

import static de.tum.cit.aet.hephaestus.mentor.composer.CompositionEvalCases.JSON;
import static de.tum.cit.aet.hephaestus.mentor.composer.CompositionEvalCases.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.testconfig.LiveLlmCredentials;
import de.tum.cit.aet.hephaestus.testconfig.LiveLlmTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Evaluates one work-place draft per case. The release script scores the checked reviews. */
@LiveLlmTest
class CompositionEvalLiveTest {

    @Test
    void shouldComposeEveryCaseWithTheLiveModel() throws Exception {
        String checkedFile = Objects.requireNonNull(
                System.getenv("COMPOSITION_EVAL_CHECKED"), "COMPOSITION_EVAL_CHECKED names the result file");
        var creds = LiveLlmCredentials.fromEnv();
        String effort = Objects.requireNonNullElse(System.getenv("COMPOSITION_EVAL_REASONING_EFFORT"), "MEDIUM");
        int maxTokens = Integer.parseInt(
                Objects.requireNonNullElse(System.getenv("COMPOSITION_EVAL_MAX_OUTPUT_TOKENS"), "32768"));
        var reasoning = ReasoningEffort.valueOf(effort);
        var transport = new LiveChatTransport(creds);
        var scenarios = CompositionEvalCases.load();
        String only = System.getenv("COMPOSITION_EVAL_CASES");

        var model = JSON.objectNode()
                .put("id", creds.model())
                .put("reasoningEffort", effort)
                .put("maxOutputTokens", maxTokens)
                .put(
                        "endpointSha256",
                        HexFormat.of()
                                .formatHex(MessageDigest.getInstance("SHA-256")
                                        .digest(creds.baseUrl()
                                                .replaceAll("/+$", "")
                                                .getBytes(StandardCharsets.UTF_8))));
        String requests = requestsDigest(scenarios);
        var revision = new ProcessBuilder("git", "rev-parse", "HEAD").start();
        String commit = new String(revision.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertThat(revision.waitFor()).isZero();
        var file = JSON.objectNode().put("version", 1).put("commit", commit);
        file.set("model", model);
        file.put("requestsSha256", requests);
        file.put("runner", "CompositionEvalLiveTest (WorkPlaceComposer, OPENAI_COMPLETIONS)");
        var cases = file.putArray("cases");
        var done = new HashSet<String>();
        Path existing = Path.of(checkedFile);
        if (Files.exists(existing)) {
            JsonNode earlier = MAPPER.readTree(Files.readAllBytes(existing));
            // The liveTest task stops after 20 minutes. A rerun resumes only the same measurement.
            assertThat(earlier.path("commit").asString()).isEqualTo(commit);
            assertThat(earlier.path("model"))
                    .as("%s holds another model's run; use another file", checkedFile)
                    .isEqualTo(model);
            assertThat(earlier.path("requestsSha256").asString())
                    .as("%s was composed from other requests; use another file", checkedFile)
                    .isEqualTo(requests);
            var earlierCases = new ArrayList<JsonNode>();
            earlier.path("cases").forEach(earlierCases::add);
            for (JsonNode entry : earlierCases) {
                // An endpoint failure measures the endpoint, not the model, so the rerun composes that case again.
                var failure = entry.path("failure");
                if (failure.isString()
                        && List.of("PROVIDER", "CAPACITY").contains(failure.asString())
                        && (only == null
                                || List.of(only.split(",", -1))
                                        .contains(entry.path("id").asString()))) continue;
                cases.add(entry);
                done.add(entry.path("id").asString());
            }
        }
        for (var scenario : scenarios) {
            if (only != null && !List.of(only.split(",", -1)).contains(scenario.id())) continue;
            if (done.contains(scenario.id())) continue;
            transport.startCase();
            var entry = compose(scenario, transport, creds.model(), reasoning, maxTokens);
            // Every HTTP request counts toward the gate's call ceiling.
            entry.put("requests", transport.requests());
            entry.set(
                    "servedModels",
                    CompositionEvalCases.strings(
                            transport.servedModels().stream().sorted().toList()));
            cases.add(entry);
            CompositionEvalCases.write(checkedFile, file);
        }
        var selected = scenarios.stream()
                .filter(scenario -> only == null || List.of(only.split(",", -1)).contains(scenario.id()))
                .map(CompositionEvalCases.Scenario::id)
                .toList();
        var completed = new ArrayList<JsonNode>();
        cases.forEach(completed::add);
        completed.removeIf(entry -> !selected.contains(entry.path("id").asString()));
        assertThat(completed).hasSize(selected.size());
        assertThat(completed).isNotEmpty().allSatisfy(entry -> {
            assertThat(entry.path("failure").isNull())
                    .as("%s completed", entry.path("id").asString())
                    .isTrue();
            assertThat(entry.path("accepted").asBoolean())
                    .as("%s accepted", entry.path("id").asString())
                    .isTrue();
        });
    }

    private static ObjectNode compose(
            CompositionEvalCases.Scenario scenario,
            LiveChatTransport transport,
            String model,
            ReasoningEffort effort,
            int maxTokens) {
        var request = JSON.objectNode()
                .put("model", model)
                .put("max_completion_tokens", maxTokens)
                .put("reasoning_effort", effort.name().toLowerCase(Locale.ROOT))
                .put("tool_choice", "required");
        var messages = request.putArray("messages");
        messages.addObject()
                .put("role", "system")
                .put("content", scenario.session().system());
        messages.addObject()
                .put("role", "user")
                .put("content", scenario.session().input());
        var tool = scenario.session().tools().getFirst();
        request.putArray("tools")
                .addObject()
                .put("type", "function")
                .putObject("function")
                .put("name", tool.name())
                .put("description", tool.description())
                .set("parameters", tool.parameters());
        long started = System.nanoTime();
        var answer = transport.call(MAPPER.writeValueAsBytes(request));
        var entry = JSON.objectNode()
                .put("id", scenario.id())
                .put("calls", 1)
                .put("elapsedMs", Duration.ofNanos(System.nanoTime() - started).toMillis());
        entry.put("accepted", false).putNull("firstAccepted").putNull("review").putArray("errors");
        if (answer.status() != 200) return entry.put("failure", "PROVIDER");
        var calls = MAPPER.readTree(answer.body())
                .path("choices")
                .path(0)
                .path("message")
                .path("tool_calls");
        var call = calls.path(0).path("function");
        if (calls.size() != 1 || !tool.name().equals(call.path("name").asString("")))
            return entry.put("failure", "NO_DECISION");
        JsonNode arguments;
        try {
            arguments = MAPPER.readTree(call.path("arguments").asString(""));
        } catch (JacksonException invalid) {
            return entry.put("failure", "NO_DECISION");
        }
        if (!arguments.isObject()) return entry.put("failure", "NO_DECISION");
        var checked = CompositionEvalCases.check(scenario, arguments);
        entry.put("accepted", checked.accepted()).put("firstAccepted", checked.accepted());
        if (checked.accepted()) entry.putNull("failure");
        else entry.put("failure", "NO_DECISION");
        entry.set("errors", CompositionEvalCases.strings(checked.errors()));
        entry.set("review", scenario.fromModel(ReviewOnWork.unwrapArguments(arguments)));
        return entry;
    }

    /** One digest over every rendered request, so a resumed file belongs to the same prompts, criteria and cases. */
    private static String requestsDigest(List<CompositionEvalCases.Scenario> scenarios) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        for (var scenario : scenarios) {
            var request = CompositionEvalCases.request(scenario)
                    .put("system", scenario.session().system());
            digest.update(request.toString().getBytes(StandardCharsets.UTF_8));
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
