package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.reactive.server.WebTestClient.ResponseSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PracticeReleaseRoutesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    PracticeRepository practices;

    @Autowired
    CatalogEntryRepository entries;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    JsonMapper mapper;

    @Autowired
    WebTestClient http;

    @Test
    void shouldPreviewDeclineReopenAcceptAndResetOnlyAsAdminOfThisWorkspace() {
        var scenario = data.scenario();
        var other = data.scenario();
        var practice = scenario.practice();
        var version = practice.getCurrentVersion();
        var definition = versions.definitionOf(version);
        var source = "offer-" + scenario.workspace().getId();
        var base = new CatalogPracticeDocument(practice.getKind(), null, definition);
        var files = DefinitionTestFixtures.workflowFiles(
                "Private check.", practice.getKind().value());
        var document = new CatalogPracticeDocument(
                practice.getKind(), null, definition, new FolderWorkflow(source, "names-issue", files));
        var entry = new CatalogEntry(CatalogEntryType.PRACTICE, source);
        entry.setKind(document.kind());
        entry.setDefinition(mapper.valueToTree(document.content()));
        entries.saveAndFlush(entry);
        practice.setCatalogSlug(source);
        practice.setCatalogBase(base);
        practices.saveAndFlush(practice);
        var root = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/";
        var slug = practice.getSlug();
        var url = root + "releases/" + slug;
        var reset = root + slug + "/catalog-customization?expectedVersionId=";
        String admin = ReviewIntegrationData.memberToken(scenario);
        String member =
                "mock-jwt-member-" + data.member(scenario.workspace().getId()).getId();
        String foreign = ReviewIntegrationData.memberToken(other);
        var first = Objects.requireNonNull(version.getId()).toString();
        var stale = Objects.requireNonNull(other.practice().getCurrentVersion().getId())
                .toString();
        var body = selection(slug, first, false);
        var answer = Map.of("expectation", "SAME", "reason", "The wording is clearer.");
        for (String token : List.of(member, foreign)) {
            denied(get(root + "releases", token));
            denied(get(url, token));
            denied(send(HttpMethod.POST, url + "/preview", token, "old", body));
            denied(send(HttpMethod.PUT, url, token, "old", body));
            denied(send(HttpMethod.DELETE, url + "?expectedVersionId=" + first, token, "old", Map.of()));
            denied(send(HttpMethod.DELETE, reset + first, token, "old", answer));
        }
        get(root + "releases", admin)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].practiceSlug")
                .isEqualTo(slug);
        String tag = etag(get(url, admin));
        send(HttpMethod.POST, url + "/preview", admin, tag, selection(slug, stale, false))
                .expectStatus()
                .isEqualTo(409);
        send(HttpMethod.PUT, url, admin, tag, selection(slug, stale, false))
                .expectStatus()
                .isEqualTo(409);
        send(HttpMethod.DELETE, url + "?expectedVersionId=" + stale, admin, tag, Map.of())
                .expectStatus()
                .isEqualTo(409);
        send(HttpMethod.DELETE, reset + stale, admin, tag, answer)
                .expectStatus()
                .isEqualTo(409);
        send(HttpMethod.DELETE, url + "?expectedVersionId=" + first, admin, tag, Map.of())
                .expectStatus()
                .isNoContent();
        get(url, admin).expectStatus().isNotFound();
        var reopened = etag(get(url + "?includeDeclined=true", admin));
        assertThat(reopened).isNotEqualTo(tag);
        var preview = etag(send(HttpMethod.POST, url + "/preview", admin, reopened, body));
        send(HttpMethod.PUT, url, admin, tag, body).expectStatus().isEqualTo(412);
        var saved = Objects.requireNonNull(send(HttpMethod.PUT, url, admin, preview, body)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        AuditedRequestCheck.acceptBulk(PracticeReleaseController.class, "accept", 2);
        String current = saved.at("/0/currentVersion/id").asString();
        assertThat(current).isNotEqualTo(first);
        assertThat(practices
                        .findByWorkspaceIdAndSlug(scenario.workspace().getId(), slug)
                        .orElseThrow()
                        .getCurrentVersion()
                        .getWorkflow())
                .isNotNull();
        String resetTag = etag(send(HttpMethod.POST, url + "/preview", admin, preview, selection(slug, current, true)));
        send(HttpMethod.DELETE, reset + current, admin, resetTag, answer)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.currentVersion.id")
                .isEqualTo(current);
    }

    private static Map<String, Object> selection(String slug, String expected, boolean reset) {
        var targets = List.of(Map.of(
                "practiceSlug",
                slug,
                "expectedVersionId",
                expected,
                "expectation",
                "SAME",
                "reason",
                "The check now reads the same evidence in a package."));
        return reset
                ? Map.of("choices", Map.of(), "workflowChoice", "OFFERED", "reset", true, "targets", targets)
                : Map.of("choices", Map.of(), "workflowChoice", "OFFERED", "targets", targets);
    }

    private static void denied(ResponseSpec response) {
        response.expectStatus().value(status -> assertThat(status).isIn(403, 404));
    }

    private static String etag(ResponseSpec response) {
        var result = response.expectStatus().isOk().expectBody(String.class).returnResult();
        assertThat(result.getResponseBody()).doesNotContain("Private check.", "eligibleWorkspaceCount");
        return Objects.requireNonNull(result.getResponseHeaders().getETag()).replace("\"", "");
    }

    private ResponseSpec get(String url, String token) {
        return http.get()
                .uri(url)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private ResponseSpec send(HttpMethod method, String url, String token, String tag, Object body) {
        return http.method(method)
                .uri(url)
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    headers.setIfMatch("\"" + tag + "\"");
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }
}
