package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.dto.CreateLearningEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningDraftDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.PublishLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.SaveLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.SetLearningStateRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.dto.CheckAgainstPracticeDTO;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** An admin writes a practice and lets Hephaestus check work against it, over the routes that the browser uses. */
public record OwnPracticeClient(WebTestClient http, String workspaceSlug, String token) {
    /** Publishes the first version of a practice. */
    public void create(String key, String summary) {
        create(key, LearningType.PRACTICE, summary);
        publish(key);
    }

    public void create(String key, LearningType type, String summary) {
        done(send(
                HttpMethod.POST,
                "/learning/entries",
                new CreateLearningEntryRequestDTO(key, type, null, null, List.of(), words(summary))));
    }

    public void publish(String key) {
        var draft = send(HttpMethod.GET, "/learning/entries/" + key + "/draft", null)
                .expectStatus()
                .isOk()
                .expectBody(LearningDraftDTO.class)
                .returnResult()
                .getResponseBody();
        done(send(
                HttpMethod.POST,
                "/learning/entries/" + key + "/draft/publish",
                new PublishLearningDraftRequestDTO(Objects.requireNonNull(draft).revision())));
    }

    /** Publishes other words after the version {@code current}. */
    public void change(String key, int current, String summary) {
        done(send(
                HttpMethod.PUT,
                "/learning/entries/" + key + "/draft",
                new SaveLearningDraftRequestDTO(null, current, false, words(summary))));
        publish(key);
    }

    public void state(String key, LearningState state) {
        done(send(HttpMethod.PATCH, "/learning/entries/" + key + "/state", new SetLearningStateRequestDTO(state)));
    }

    public WebTestClient.ResponseSpec check(String key, String itemKind) {
        return send(HttpMethod.PUT, "/workflows/from-practices/" + key, new CheckAgainstPracticeDTO(itemKind));
    }

    private static LearningContentDTO words(String summary) {
        return new LearningContentDTO(
                "Words of the team",
                summary,
                "## Why it helps\n\n" + summary,
                List.of(),
                null,
                null,
                LearningSource.PAGE,
                null,
                null);
    }

    public WebTestClient.ResponseSpec send(HttpMethod method, String path, @Nullable Object body) {
        var request = http.method(method)
                .uri("/workspaces/" + workspaceSlug + path)
                .headers(headers -> headers.setBearerAuth(token));
        return body == null
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange();
    }

    private static void done(WebTestClient.ResponseSpec answer) {
        answer.expectStatus().is2xxSuccessful().expectBody(Void.class);
    }
}
