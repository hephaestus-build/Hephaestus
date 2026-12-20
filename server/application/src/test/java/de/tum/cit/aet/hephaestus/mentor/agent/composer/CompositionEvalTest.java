package de.tum.cit.aet.hephaestus.mentor.agent.composer;

import static de.tum.cit.aet.hephaestus.mentor.agent.composer.CompositionEvalCases.JSON;
import static de.tum.cit.aet.hephaestus.mentor.agent.composer.CompositionEvalCases.MAPPER;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Every labelled composition case renders through main's review composer, and main's acceptance check accepts each
 * reference composition. On request it writes files: {@code COMPOSITION_EVAL_REQUESTS} names the file for the model
 * requests, {@code COMPOSITION_EVAL_GATE} the file for the check of every labelled composition, and
 * {@code COMPOSITION_EVAL_OUTPUTS} with {@code COMPOSITION_EVAL_CHECKED} a model run to check and the file for its
 * result.
 */
@Tag("unit")
class CompositionEvalTest {

    /**
     * Line 15 of the label case's view, as the turn prints the cited source: numbered, with its indentation. A quote
     * holds the same code without the number, and the diff marks it {@code +}.
     */
    private static final String SOURCE_LINE =
            "[L15]             .accessibilityLabel(isPaused ? \"Resume run\" : \"Pause run\")";

    /** That line in either view the turn can print: the file, or the change with its {@code +}. */
    private static final String SOURCE_VIEWS = "\\[L15\\] \\+? *\\.accessibilityLabel\\(isPaused";

    @Test
    void shouldNameEveryWorkItemInThePrivatePageControls() throws Exception {
        var scenarios = CompositionEvalCases.privateScenarios(CompositionEvalCases.load());
        for (var scenario : scenarios) {
            if (!scenario.destination().equals("PRACTICE_PAGE")) continue;
            var support = Objects.requireNonNull(scenario.admission().practicePageSupport());
            for (var practice : support.path("practices")) {
                var occurrences = practice.path("occurrences");
                for (var occurrence : occurrences) {
                    var item = occurrence.path("item");
                    assertThat(scenario.turn())
                            .contains(
                                    item.path("title").asString(),
                                    item.path("url").asString());
                }
            }
        }
    }

    @Test
    void shouldRejectPrivatePiecesOnADestinationTheTurnDoesNotRoute() throws Exception {
        var scenarios = CompositionEvalCases.privateScenarios(CompositionEvalCases.load());
        assertThat(scenarios).hasSize(16);
        for (var scenario : scenarios) {
            var feedback = JSON.objectNode().putArray("feedback");
            for (var result : scenario.admission().results()) {
                if (!result.path("outcome").asString().equals("NOT_MET")) continue;
                var piece = feedback.addObject()
                        .put("destination", scenario.destination())
                        .put("practiceSlug", result.path("practiceSlug").asString())
                        .put("action", "WITHHOLD")
                        .put("withholdReason", "BELOW_BAR");
                piece.putArray("basedOn").add(result.path("resultId").asString());
            }
            var packageValue = JSON.objectNode();
            packageValue.set("feedback", feedback);
            assertThat(scenario.check(packageValue).accepted())
                    .as(scenario.id())
                    .isTrue();
            var wrongDestination = (ObjectNode) feedback.get(0);
            wrongDestination.put(
                    "destination", scenario.destination().equals("PRACTICE_PAGE") ? "CONVERSATION" : "PRACTICE_PAGE");
            assertThat(scenario.check(packageValue).accepted())
                    .as("closed destination in %s", scenario.id())
                    .isFalse();
        }
    }

    @Test
    void shouldAcceptAPagePatternWithTwoItemsAndRefuseTheSamePieceWithOne() throws Exception {
        var scenarios = CompositionEvalCases.privateScenarios(CompositionEvalCases.load());
        var two = scenarios.stream()
                .filter(each -> each.id().equals("gh-a-01-menu-view-does-its-own-networking/PRACTICE_PAGE/2"))
                .findFirst()
                .orElseThrow();
        var one = scenarios.stream()
                .filter(each -> each.id().equals("gh-a-01-menu-view-does-its-own-networking/PRACTICE_PAGE/1"))
                .findFirst()
                .orElseThrow();
        var piece = JSON.objectNode()
                .put("destination", "PRACTICE_PAGE")
                .put("practiceSlug", "keeps-views-free-of-networking-and-persistence")
                .put("action", "NEW")
                .put("title", "Data access inside views")
                .put(
                        "body",
                        "Your views request and decode data across these two menu changes, coupling their rendering to data access.")
                .put(
                        "nextStep",
                        "For your next view change, put the request and decoding in a model or store and call it from the view.");
        piece.putArray("basedOn")
                .add(two.admission().results().get(0).path("resultId").asString());
        var draft = JSON.objectNode();
        draft.putArray("feedback").add(piece);
        assertThat(two.check(draft).accepted()).isTrue();
        assertThat(one.check(draft).accepted()).isFalse();
    }

    @Test
    void shouldShowOnlyProvenSourceForThePrivateDestinationsRoutedConcerns() throws Exception {
        var scenario = CompositionEvalCases.privateScenarios(CompositionEvalCases.load()).stream()
                .filter(each -> each.id().equals("gh-a-11-label-claim-contradicted-by-code/CONVERSATION/2"))
                .findFirst()
                .orElseThrow();
        scenario.admission().results().forEach(result -> result.put("publicEligible", false));
        var files = scenario.files();
        var captured = new CapturedWork(files, MAPPER);
        var index = files.json(SandboxLayout.MANIFEST_PATH, MAPPER).orElseThrow();
        String turn = ComposerTurns.privateTurn(
                files, captured, scenario.request(), scenario.admission(), null, scenario.routes(), List.of());
        assertThat(turn).contains(SOURCE_LINE);
        var publicConcern = scenario.admission().results().get(0).deepCopy();
        publicConcern.put("publicEligible", true).put("resultId", "00000000-0000-0000-0000-000000000001");
        // The copy cites nothing of its own: a private result carries its citations in both places.
        publicConcern.putArray("citations");
        ((ObjectNode) publicConcern.path("evidence")).putArray("citations");
        for (JsonNode problem : publicConcern.path("problems")) {
            ((ObjectNode) problem).put("id", "00000000-0000-0000-0000-000000000002");
            ((ObjectNode) problem).putArray("citations");
        }
        scenario.admission().results().add(publicConcern);
        var publicRequest = new PrivateFeedback.Request(Map.of("ON_WORK", 3), 2, List.of());
        var publicTurn = ComposerTurns.reviewTurn(
                files,
                captured,
                index,
                files.json(ComposerFiles.PRACTICE_INDEX, MAPPER).orElseThrow(),
                scenario.admission(),
                publicRequest,
                JSON.objectNode(),
                List.of(),
                PrimarySource.captured(files, index, ComposerFiles.CONTEXT_ROOT, ComposerFiles.REPOSITORY_ROOT));
        assertThat(publicTurn.text()).doesNotContainPattern(SOURCE_VIEWS);
        assertThat(ComposerTurns.privateTurn(
                        files, captured, scenario.request(), scenario.admission(), null, Map.of(), List.of()))
                .doesNotContainPattern(SOURCE_VIEWS);
        var closedConversation = new PrivateFeedback.Request(Map.of("PRACTICE_PAGE", 3), 2, List.of());
        assertThat(ComposerTurns.privateTurn(
                        files, captured, closedConversation, scenario.admission(), null, scenario.routes(), List.of()))
                .doesNotContainPattern(SOURCE_VIEWS);
        for (JsonNode text : index.path("citableTexts"))
            files.put(text.path("stagedPath").asString(), "tampered".getBytes(StandardCharsets.UTF_8));
        assertThat(ComposerTurns.privateTurn(
                        files, captured, scenario.request(), scenario.admission(), null, scenario.routes(), List.of()))
                .doesNotContainPattern(SOURCE_VIEWS)
                .contains("Not shown");
    }

    @Test
    void shouldRenderEveryCaseAndAcceptEachReferenceComposition() throws Exception {
        var requests = JSON.arrayNode();
        var gate = JSON.arrayNode();
        var scenarios = new LinkedHashMap<String, CompositionEvalCases.Scenario>();
        var refused = new ArrayList<String>();
        for (var scenario : CompositionEvalCases.load()) {
            assertThat(scenarios.put(scenario.id(), scenario))
                    .as("repeated case id %s", scenario.id())
                    .isNull();
            assertThat(scenario.turn().text()).as(scenario.id()).contains("## The review to write");
            if (scenario.id().equals("gh-a-11-label-claim-contradicted-by-code"))
                assertThat(scenario.turn().text()).contains(SOURCE_LINE);
            requests.add(CompositionEvalCases.request(scenario));
            for (JsonNode composition : scenario.item().path("compositions")) {
                var checked = CompositionEvalCases.check(scenario, scenario.toModel(composition.path("review")));
                gate.addObject()
                        .put("caseId", scenario.id())
                        .put("compositionId", composition.path("id").asString())
                        .put("accepted", checked.accepted())
                        .set("errors", CompositionEvalCases.strings(checked.errors()));
                if (!"reference".equals(composition.path("id").asString())) continue;
                if (!checked.accepted()) refused.add(scenario.id() + ": " + String.join("; ", checked.errors()));
            }
        }

        String requestsFile = System.getenv("COMPOSITION_EVAL_REQUESTS");
        if (requestsFile != null) {
            var file = JSON.objectNode().put("version", 1).put("system", CompositionEvalCases.system());
            file.set("cases", requests);
            CompositionEvalCases.write(requestsFile, file);
        }
        String gateFile = System.getenv("COMPOSITION_EVAL_GATE");
        if (gateFile != null) {
            var file = JSON.objectNode().put("version", 1);
            file.set("checks", gate);
            CompositionEvalCases.write(gateFile, file);
        }
        String outputs = System.getenv("COMPOSITION_EVAL_OUTPUTS");
        String checkedFile = System.getenv("COMPOSITION_EVAL_CHECKED");
        if (outputs != null && checkedFile != null)
            CompositionEvalCases.write(
                    checkedFile,
                    CompositionEvalCases.checkRun(MAPPER.readTree(Files.readAllBytes(Path.of(outputs))), scenarios));
        assertThat(scenarios).isNotEmpty();
        assertThat(refused)
                .as("main's composer refuses these reference compositions")
                .isEmpty();
    }

    @Test
    void shouldGradeTheReviewThatTheComposerLoopPublishedWhenTheModelSendsTheReferenceReview() throws Exception {
        var scenario = CompositionEvalCases.load().getFirst();
        JsonNode reference = reference(scenario);
        var script = JSON.objectNode();
        var responses = script.putArray("responses");
        responses.addObject().put("tool", "check_package").set("arguments", scenario.toModel(reference));
        responses
                .addObject()
                .put("tool", "publish_package")
                .putObject("arguments")
                .put("draftId", "${draftId}");

        var entry = CompositionEvalCases.compose(
                scenario.id(),
                CompositionEvalCases.basis(scenario, null, 4_000),
                FeedbackDestination.ON_WORK,
                scenario::fromModel,
                ComposerReplay.replayed(script));

        assertThat(entry.path("failure").isNull()).as(entry.toString()).isTrue();
        assertThat(entry.path("accepted").asBoolean()).isTrue();
        assertThat(entry.path("firstAccepted").asBoolean()).isTrue();
        assertThat(entry.path("errors")).isEmpty();
        assertThat(entry.path("review"))
                .isEqualTo(scenario.fromModel(ReviewOnWork.unwrapArguments(scenario.toModel(reference))));
    }

    @Test
    void shouldGradeAPrivateCaseThatTheComposerLoopPublishedForItsDestination() throws Exception {
        var scenario = CompositionEvalCases.privateScenarios(CompositionEvalCases.load())
                .getFirst();
        var feedback = JSON.objectNode();
        var pieces = feedback.putArray("feedback");
        for (var result : scenario.admission().results()) {
            if (!result.path("outcome").asString().equals("NOT_MET")) continue;
            var piece = pieces.addObject()
                    .put("destination", scenario.destination())
                    .put("practiceSlug", result.path("practiceSlug").asString())
                    .put("action", "WITHHOLD")
                    .put("withholdReason", "BELOW_BAR");
            piece.putArray("basedOn").add(result.path("resultId").asString());
        }
        var script = JSON.objectNode();
        var responses = script.putArray("responses");
        responses.addObject().put("tool", "check_package").set("arguments", feedback);
        responses
                .addObject()
                .put("tool", "publish_package")
                .putObject("arguments")
                .put("draftId", "${draftId}");

        var entry = CompositionEvalCases.compose(
                scenario.id(),
                CompositionEvalCases.basis(scenario, null, 4_000),
                FeedbackDestination.valueOf(scenario.destination()),
                review -> review,
                ComposerReplay.replayed(script));

        assertThat(entry.path("failure").isNull()).as(entry.toString()).isTrue();
        assertThat(entry.path("accepted").asBoolean()).isTrue();
        assertThat(entry.path("review").path("feedback")).hasSize(pieces.size());
    }

    @Test
    void shouldRecordNoDecisionWhenTheComposerLoopsModelNeverChecksADraft() throws Exception {
        var scenario = CompositionEvalCases.load().getFirst();
        var script = JSON.objectNode();
        script.putArray("responses").addObject().put("text", "I have nothing to add.");

        var entry = CompositionEvalCases.compose(
                scenario.id(),
                CompositionEvalCases.basis(scenario, null, 4_000),
                FeedbackDestination.ON_WORK,
                scenario::fromModel,
                ComposerReplay.replayed(script));

        assertThat(entry.path("accepted").asBoolean()).isFalse();
        assertThat(entry.path("failure").isString()).as(entry.toString()).isTrue();
        assertThat(entry.path("firstAccepted").isNull()).isTrue();
        assertThat(entry.path("review").isNull()).isTrue();
    }

    @Test
    void shouldSendAFailedModelRequestOnceAndRecordTheProviderFailure() throws Exception {
        var scenario = CompositionEvalCases.load().getFirst();
        var requests = new int[] {0};

        var entry = CompositionEvalCases.compose(
                scenario.id(),
                CompositionEvalCases.basis(scenario, null, 4_000),
                FeedbackDestination.ON_WORK,
                scenario::fromModel,
                body -> {
                    requests[0]++;
                    return new ModelAnswer(503, new byte[0], null);
                });

        assertThat(requests[0]).isEqualTo(1);
        assertThat(entry.path("calls").asInt()).isEqualTo(1);
        assertThat(entry.path("accepted").asBoolean()).isFalse();
        assertThat(entry.path("failure").asString()).isEqualTo("PROVIDER");
    }

    private static JsonNode reference(CompositionEvalCases.Scenario scenario) {
        for (JsonNode composition : scenario.item().path("compositions"))
            if ("reference".equals(composition.path("id").asString())) return composition.path("review");
        throw new IllegalStateException(scenario.id() + " has no reference composition");
    }
}
