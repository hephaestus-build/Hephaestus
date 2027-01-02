package de.tum.cit.aet.hephaestus.learning.entry.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningCatalog;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** An admin's client writes outcomes and resources with a real token. */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class LearningToolsIntegrationTest extends RealAuthIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SVG =
            "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1 1\"><title>A test</title></svg>";
    private static final String PAGE = "## Why it helps\n\n![A test](a-test.svg)";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private LearningCatalog catalog;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private McpAuthorizationFlow flow;
    private String cookie;
    private String slug;
    private String token;

    @BeforeEach
    void connectAnAdminsClient() {
        flow = new McpAuthorizationFlow(webTestClient, cookieName);
        slug = "learning-tools-" + UUID.randomUUID().toString().substring(0, 8);
        cookie = flow.signIn(slug);
        var workspace = new Workspace();
        workspace.setWorkspaceSlug(slug);
        workspace.setDisplayName("Learning tools");
        workspace.setAccountLogin(slug + "-org");
        workspace.setAccountType(AccountType.ORG);
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaces, fixtureSql, workspace);
        var membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), McpAuthorizationFlow.accountId(cookie)));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        memberships.save(membership);
        token = flow.connect(cookie, slug, "practices:read practices:write practices:publish")
                .accessToken();
    }

    @Test
    void shouldWriteAPracticeFromItsDraftToItsVersions() {
        answer("create_learning_entry", Map.of("key", "testing", "type", "COMPETENCY", "name", "Testing"));
        int first = revision(answer(
                "create_learning_entry",
                Map.of(
                        "key",
                        "small-tests",
                        "type",
                        "PRACTICE",
                        "source",
                        "PAGE",
                        "name",
                        "Small",
                        "helpsWith",
                        List.of("testing"))));
        assertThat(problem("publish_learning_draft", Map.of("key", "small-tests", "expectedRevision", first))
                        .path("status")
                        .asInt())
                .as("no summary and no page yet")
                .isEqualTo(400);

        var saved = answer("save_learning_draft", draft("small-tests", first, "First words", SVG));
        assertThat(revision(saved)).isGreaterThan(first);
        var published =
                answer("publish_learning_draft", Map.of("key", "small-tests", "expectedRevision", revision(saved)));
        assertThat(published.path("state").asString()).isEqualTo("ACTIVE");
        assertThat(published.path("draftRevision").isNull()).isTrue();
        assertThat(published.path("helpsWith").path(0).asString()).isEqualTo("testing");

        // The client changes the words and does not send the drawing again.
        int second = revision(answer("save_learning_draft", newDraft("small-tests", "Second words")));
        int third = revision(answer("save_learning_draft", draft("small-tests", second, "Third words", null)));
        answer("publish_learning_draft", Map.of("key", "small-tests", "expectedRevision", third));
        var read = answer("get_learning_entry", Map.of("key", "small-tests"));
        assertThat(read.path("name").asString()).isEqualTo("Third words");
        assertThat(read.path("pictures").path(0).asString()).isEqualTo("a-test.svg");
        assertThat(answer("get_learning_entry", Map.of("key", "small-tests", "picture", "a-test.svg"))
                        .path("svg")
                        .asString())
                .isEqualTo(SVG);

        assertThat(answer("get_learning_version", Map.of("key", "small-tests", "number", 1))
                        .path("name")
                        .asString())
                .isEqualTo("First words");
        answer("use_learning_version", Map.of("key", "small-tests", "number", 1, "currentVersion", 2));
        assertThat(answer("list_learning_versions", Map.of("key", "small-tests"))
                        .path("versions")
                        .valueStream()
                        .filter(version -> version.path("current").asBoolean())
                        .map(version -> version.path("name").asString()))
                .containsExactly("First words");
    }

    @Test
    void shouldRefuseAStaleDraftWithoutTheNameOfWhoSavedIt() {
        int seen = revision(answer(
                "create_learning_entry",
                Map.of("key", "small-tests", "type", "PRACTICE", "source", "PAGE", "name", "Small")));
        answer("save_learning_draft", draft("small-tests", seen, "Their words", SVG));

        var problem = problem("save_learning_draft", draft("small-tests", seen, "My words", SVG));
        assertThat(problem.path("status").asInt()).isEqualTo(409);
        assertThat(problem.path("reason").asString()).isEqualTo("CHANGED");
        assertThat(problem.path("updatedBy").isNull()
                        || problem.path("updatedBy").isMissingNode())
                .isTrue();
        var draft = answer("get_learning_draft", Map.of("key", "small-tests"));
        assertThat(draft.path("name").asString()).isEqualTo("Their words");
        assertThat(draft.has("updatedBy")).isFalse();
    }

    /** No tool lets this admin open the item that the guide points to. */
    @Test
    void shouldHideAClosedPlaceInEachReadAndKeepItInASave() {
        Map<String, Object> guide = Map.of("key", "our-guide");
        answer("create_learning_entry", Map.of("key", "our-guide", "type", "GUIDE", "source", "PAGE", "name", "Ours"));
        PostgreSQLTestContainer.ownerJdbc().update("""
                WITH place AS (INSERT INTO public.item(workspace_id,kind,submission_id)
                    SELECT id,'figma.board',1 FROM public.workspace WHERE slug=? RETURNING id,workspace_id)
                UPDATE public.learning_entry_version v SET source='ITEM',page=NULL,item_id=place.id,part_type='file',
                    part_key='secret.md',revision=nextval('public.learning_draft_revision_seq')
                FROM place WHERE v.workspace_id=place.workspace_id
                """, slug);

        var read = answer("get_learning_draft", guide);
        var draft = draft("our-guide", read.path("revision").asInt(), "Other words", null);
        draft.put("pictures", List.of());
        draft.put("page", null);
        draft.put("source", "ITEM");
        draft.put("placeHidden", read.path("placeHidden").asBoolean());
        int saved = revision(answer("save_learning_draft", draft));
        answer("publish_learning_draft", Map.of("key", "our-guide", "expectedRevision", saved));

        for (var answer : List.of(
                read,
                answer("get_learning_version", Map.of("key", "our-guide", "number", 1)),
                answer("get_learning_entry", guide))) {
            assertThat(answer.path("placeHidden").asBoolean()).isTrue();
            assertThat(answer.toString()).doesNotContain("secret.md");
        }
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT name FROM public.learning_entry_version WHERE part_key='secret.md'",
                                String.class))
                .contains("Other words");
    }

    @Test
    void shouldArrangeArchiveAndDelete() {
        for (var key : List.of("testing", "reading"))
            answer("create_learning_entry", Map.of("key", key, "type", "COMPETENCY", "name", key));
        int draft = 0;
        for (var key : List.of("small-tests", "fast-tests"))
            draft = revision(answer(
                    "create_learning_entry", Map.of("key", key, "type", "PRACTICE", "source", "PAGE", "name", key)));

        answer("set_learning_helped_by", change("testing", List.of(), List.of("small-tests", "fast-tests")));
        assertThat(keys(answer(
                                "set_learning_helped_by",
                                change(
                                        "testing",
                                        List.of("small-tests", "fast-tests"),
                                        List.of("fast-tests", "small-tests")))
                        .path("helpedBy")))
                .containsExactly("fast-tests", "small-tests");
        assertThat(keys(answer("set_learning_helps_with", change("small-tests", List.of("testing"), List.of("reading")))
                        .path("helpsWith")))
                .containsExactly("reading");
        assertThat(problem("set_learning_helps_with", change("small-tests", List.of("testing"), List.of()))
                        .path("status")
                        .asInt())
                .isEqualTo(409);

        answer(
                "set_competency_order",
                Map.of("from", List.of("testing", "reading"), "to", List.of("reading", "testing")));
        assertThat(answer("list_learning_entries", Map.of("type", "COMPETENCY"))
                        .path("entries")
                        .valueStream()
                        .map(entry -> entry.path("key").asString()))
                .containsExactly("reading", "testing");

        var look = new HashMap<String, Object>();
        look.put("key", "testing");
        look.put("icon", "TestTube");
        look.put("color", null);
        answer("set_competency_look", look);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList("SELECT icon FROM learning_entry WHERE key='testing'", String.class))
                .containsExactly("TestTube");
        assertThat(problem("delete_learning_entry", Map.of("key", "fast-tests", "expectedRevision", 1))
                        .path("status")
                        .asInt())
                .as("it has another draft")
                .isEqualTo(409);
        assertThat(answer("delete_learning_entry", Map.of("key", "fast-tests", "expectedRevision", draft))
                        .path("deleted")
                        .asBoolean())
                .isTrue();
        assertThat(problem("set_learning_entry_state", Map.of("key", "testing", "state", "ARCHIVED"))
                        .path("status")
                        .asInt())
                .as("nobody published it")
                .isEqualTo(400);
    }

    @Test
    void shouldTakeFromTheCatalogAndDecideAboutANewerText() {
        var key = catalog.offered()
                .values()
                .iterator()
                .next()
                .content()
                .helpedBy()
                .getLast();
        assertThat(answer("list_offered_learning", Map.of()).path("offered").size())
                .isEqualTo(LearningTools.PAGE_SIZE);
        var offered = answer("get_offered_learning", Map.of("key", key));
        assertThat(offered.path("page").asString())
                .as("the admin reads the text before people do")
                .isNotBlank();
        assertThat(answer(
                                "take_from_learning_catalog",
                                Map.of(
                                        "key",
                                        key,
                                        "offeredTag",
                                        offered.path("offeredTag").asString()))
                        .path("origin")
                        .asString())
                .isEqualTo("CATALOG");
        answer("set_learning_entry_state", Map.of("key", key, "state", "ARCHIVED"));
        answer("set_learning_entry_state", Map.of("key", key, "state", "ACTIVE"));

        try {
            changeCatalog(key, "Newer words");
            assertThat(answer("list_learning_releases", Map.of()).path("releases"))
                    .hasSize(1);
            var first = answer("get_learning_release", Map.of("key", key));
            assertThat(first.path("offered").path("name").asString()).isEqualTo("Newer words");
            changeCatalog(key, "Newest words");
            assertThat(problem("take_learning_release", decision(key, first))
                            .path("status")
                            .asInt())
                    .as("the admin compared another text")
                    .isEqualTo(409);

            var second = answer("get_learning_release", Map.of("key", key));
            assertThat(answer("keep_own_learning_text", decision(key, second))
                            .path("releaseOffered")
                            .asBoolean())
                    .isFalse();
            changeCatalog(key, "Later words");
            var taken =
                    answer("take_learning_release", decision(key, answer("get_learning_release", Map.of("key", key))));
            assertThat(taken.path("name").asString()).isEqualTo("Later words");
        } finally {
            PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM public.learning_catalog_entry WHERE key=?", key);
        }
    }

    /** People read a publication at once, so a client that may only change drafts cannot make one. */
    @Test
    void shouldAskForThePublishScopeBeforePeopleReadOtherWords() {
        answer(
                "create_learning_entry",
                Map.of("key", "small-tests", "type", "PRACTICE", "source", "PAGE", "name", "Small"));
        var drafts =
                flow.connect(cookie, slug, "practices:read practices:write").accessToken();
        for (var tool : List.of(
                "publish_learning_draft",
                "use_learning_version",
                "take_from_learning_catalog",
                "take_learning_release",
                "keep_own_learning_text"))
            flow.callTool(drafts, slug, request(tool, Map.of("key", "small-tests")))
                    .expectStatus()
                    .isEqualTo(HttpStatus.FORBIDDEN);
    }

    private void changeCatalog(String key, String name) {
        var words = new CatalogContentDTO(
                new LearningContentDTO(
                        name,
                        "What it is about.",
                        "How to do it.",
                        List.of(),
                        null,
                        null,
                        LearningSource.PAGE,
                        null,
                        null),
                null,
                null,
                List.of());
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO public.learning_catalog_entry(key,type,content) VALUES (?,?,?::jsonb)"
                                + " ON CONFLICT (key) DO UPDATE SET content=excluded.content",
                        key,
                        LearningType.PRACTICE.name(),
                        JSON.writeValueAsString(words));
    }

    private static Map<String, Object> decision(String key, JsonNode release) {
        return Map.of(
                "key",
                key,
                "currentVersion",
                release.path("currentVersion").asInt(),
                "offeredTag",
                release.path("offeredTag").asString());
    }

    private static Map<String, Object> change(String key, List<String> from, List<String> to) {
        return Map.of("key", key, "from", from, "to", to);
    }

    private static Map<String, Object> draft(
            String key, @Nullable Integer revision, String name, @Nullable String svg) {
        var picture = new HashMap<String, Object>();
        picture.put("fileName", "a-test.svg");
        picture.put("svg", svg);
        var draft = new HashMap<String, Object>();
        draft.put("key", key);
        draft.put("expectedRevision", revision);
        draft.put("currentVersion", null);
        draft.put("placeHidden", false);
        draft.put("name", name);
        draft.put("summary", "What it is about.");
        draft.put("page", PAGE);
        draft.put("pictures", List.of(picture));
        draft.put("doneWhen", null);
        draft.put("minutes", null);
        draft.put("source", "PAGE");
        draft.put("webAddress", null);
        draft.put("place", null);
        return draft;
    }

    /** Starts from version 1. */
    private Map<String, Object> newDraft(String key, String name) {
        var draft = draft(key, null, name, null);
        draft.put("currentVersion", 1);
        return draft;
    }

    private static int revision(JsonNode entry) {
        return entry.path("draftRevision").asInt();
    }

    private static List<String> keys(JsonNode list) {
        return list.valueStream().map(JsonNode::asString).toList();
    }

    private JsonNode answer(String tool, Map<String, Object> arguments) {
        var result = call(tool, arguments);
        assertThat(result.path("isError").asBoolean())
                .as("%s: %s", tool, result.path("content"))
                .isFalse();
        return result.path("structuredContent");
    }

    private JsonNode problem(String tool, Map<String, Object> arguments) {
        var result = call(tool, arguments);
        assertThat(result.path("isError").asBoolean()).as(tool).isTrue();
        return result.path("_meta").path("build.hephaestus/problem");
    }

    private JsonNode call(String tool, Map<String, Object> arguments) {
        var body = flow.callTool(token, slug, request(tool, arguments))
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        return JSON.readTree(Objects.requireNonNull(body)).path("result");
    }

    private static String request(String tool, Map<String, Object> arguments) {
        return JSON.writeValueAsString(Map.of(
                "jsonrpc",
                "2.0",
                "id",
                1,
                "method",
                "tools/call",
                "params",
                Map.of("name", tool, "arguments", arguments)));
    }
}
