package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.export.AccountExport;
import de.tum.cit.aet.hephaestus.core.auth.export.AccountExportRepository;
import de.tum.cit.aet.hephaestus.core.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.core.mcp.McpTool;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.web.ApiPath;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspace.authorization.RequireWorkspaceOwner;
import java.lang.reflect.AnnotatedElement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ValueConstants;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The canary sweep of ADR 0167 decision 3 (R3-1c-b2): only a reader whom the content audience guard admits reads a team
 * review's content, on any route. One team review carries a marker in every text column it owns, and a person's review,
 * its twin, carries another. Every GET route of the API is probed as four readers, or listed with the reason it is not.
 *
 * <ul>
 *   <li>A plain member of the workspace outside the team, and a member removed from the team, never read the team's
 *       marker, whatever the route answers.
 *   <li>A current member and staff (the workspace's owner) are admitted. The sweep proves that it reaches the team's
 *       content by finding the marker for each of them on the routes that serve it to them.
 *   <li>The twin's marker shows that a route serves review content at all.
 *   <li>What the team's review addressed to the removed member, and the version they wrote, carry a third marker. Their
 *       own export holds it (ADR 0167 decision 3's one exception), and no route serves them the team's marker.
 * </ul>
 *
 * A new GET route is either probed or listed here: the inventory test fails on one that is neither. A probed route
 * needs a control (an admitted reader gets a marker back), or a reason in {@code NO_REVIEW_CONTENT}, unless only staff
 * may call it: then the role refuses every reader that the guard refuses.
 */
@Tag("integration")
class TeamContentCanarySweepIntegrationTest extends BaseIntegrationTest {
    private static final String TEAM = "TEAMCANARY7Q2X";
    private static final String TWIN = "TWINCANARY4K9W";
    /** What the team's review addressed to the removed member, or what they wrote: theirs to export (ADR 0167). */
    private static final String OWN = "OWNCANARY8R3V";

    private static final String OWN_EXPORT = "/user/exports/{id}/download";
    private static final Pattern VARIABLE = Pattern.compile("\\{\\*?(\\w+)}");

    /** The workspace prefix of a route, as the mappings spell it below the API prefix. */
    private static final String W = "/workspaces/{workspaceSlug}";

    /**
     * GET routes that the sweep does not probe, by path below the API prefix, with the reason. A route that serves review
     * content is never listed for convenience: it is probed.
     */
    private static final Map<String, String> NOT_PROBED = Map.ofEntries(
            Map.entry("/.well-known/oauth-protected-resource/{*resourcePath}", "OAuth metadata; no review content."),
            Map.entry("/admin/person-data/{id}", "Instance admin only: no reader of this sweep reaches it."),
            Map.entry("/auth/client/configuration", "An installed client's sign-in settings; no review content."),
            Map.entry("/auth/dev-login/client", "A development sign-in for an installed client; no review content."),
            Map.entry("/auth/login", "The start of an OAuth sign-in; no review content."),
            Map.entry("/admin/practice-catalog/groups/{slug}", "The instance's practice catalog; no review content."),
            Map.entry(
                    "/admin/practice-catalog/practices/{slug}", "The instance's practice catalog; no review content."),
            Map.entry(
                    "/admin/practice-catalog/practices/{slug}/release",
                    "The instance's practice catalog; no review content."),
            Map.entry("/admin/support-shares/{shareId}", "Instance admin only: no reader of this sweep reaches it."),
            Map.entry(
                    "/internal/agent/runs/{runId}/context",
                    "A sandbox's own run token, not a person; the run's subject is the guard's input (R3-1c-a)."),
            Map.entry(
                    "/internal/agent/runs/{runId}/runtime",
                    "A sandbox's own run token, not a person; the run's subject is the guard's input (R3-1c-a)."),
            Map.entry(
                    "/internal/agent/runs/{runId}/runtime/workspace",
                    "A sandbox's own run token, not a person; the run's subject is the guard's input (R3-1c-a)."),
            Map.entry("/mcp/oauth/requests/{requestId}", "An OAuth consent request; no review content."),
            Map.entry("/oauth/callback/{kind}", "An OAuth callback; no review content."),
            Map.entry("/public/usage/{period}", "Instance-wide counts that never name a review (ADR 0125)."),
            Map.entry(
                    "/public/workspaces/{slug}/activity/people/{login}",
                    "Public activity of provider work by login; it holds no review content (ADR 0045)."),
            Map.entry(
                    "/public/workspaces/{slug}/activity/people/{login}/work",
                    "Public activity of provider work by login; it holds no review content (ADR 0045)."),
            Map.entry(
                    "/user/public-activity/workspaces/{slug}/onboarding",
                    "The person's own public-activity choice; no review content."),
            Map.entry(
                    W + "/activity/members/{login}/open-work",
                    "Provider work by login; it holds no review content (ADR 0045)."),
            Map.entry(
                    W + "/activity/people/{userId}",
                    "Provider activity of a provider user; it holds no review content (ADR 0045)."),
            Map.entry(
                    W + "/activity/people/{userId}/work",
                    "Provider activity of a provider user; it holds no review content (ADR 0045)."),
            Map.entry(
                    W + "/connections/{connectionId}/provider-repairs",
                    "An integration connection; no review content."),
            Map.entry(W + "/connections/{connectionId}/sync", "An integration connection; no review content."),
            Map.entry(W + "/connections/{connectionId}/sync/jobs", "An integration connection; no review content."),
            Map.entry(
                    W + "/connections/{connectionId}/sync/resources", "An integration connection; no review content."),
            Map.entry(W + "/connections/{id}", "An integration connection; no review content."),
            Map.entry(
                    W + "/conversation/entries/{entryId}/thread",
                    "Only the asker's own conversation (owner policy, TwoPeopleOneWorkspaceRouteTest)."),
            Map.entry(
                    W + "/conversation/events",
                    "A stream of the asker's own conversation events, which never ends a response."),
            Map.entry(W + "/sync/events", "A stream of sync progress, which never ends a response; no review content."),
            Map.entry(
                    W + "/practice-catalog/adoption/groups/{slug}", "A catalog group's definition; no review content."),
            Map.entry(W + "/practice-catalog/adoption/{slug}", "A catalog practice's definition; no review content."),
            Map.entry(
                    W + "/practice-trials/{trialId}",
                    "A trial is never a team review: it records no observation (ADR 0167 decision 1)."),
            Map.entry(
                    W + "/practices/feedback/on-work",
                    "The seed has no provider address to fill the required url. It returns no bodies, and it drops"
                            + " team feedback (TeamAudience.FEEDBACK in DeliveredWorkFeedbackRepository)."),
            Map.entry(W + "/practices/releases/{slug}", "A practice release's definition; no review content."),
            Map.entry(
                    W + "/practices/review-context",
                    "The seed has no provider address to fill the required url. It returns an item reference and"
                            + " what the caller may do, never review content."),
            Map.entry(
                    W + "/practices/tiles",
                    "The reader's own counts beside a workspace's middle half; no review text (ADR 0125)."),
            Map.entry(
                    W + "/slack/channels/{slackChannelId}/consent-events",
                    "A Slack channel's consent events; no review content."));

    /**
     * Probed GET routes that serve no review content, by path below the API prefix, with the reason. The sweep still
     * probes each of them as every reader, so a leak fails it, but no reader can get a marker back to prove the route
     * reaches review content. A listed route that does return a marker fails the sweep: it is not listed.
     */
    private static final Map<String, String> NO_REVIEW_CONTENT = Map.ofEntries();

    /** Routes that must serve the team's content to an admitted reader: the sweep's proof that it reaches it. */
    private static final Map<Reader, Set<String>> SHOWN = Map.of(
            Reader.MEMBER,
                    Set.of(
                            W + "/reviews/{reviewId}",
                            W + "/reviews/{reviewId}/results",
                            W + "/reviews/{reviewId}/compare"),
            Reader.STAFF,
                    Set.of(W + "/practices/reviews/results/{resultId}", W + "/practices/reviews/problems/{problemId}"));

    private enum Reader {
        PLAIN,
        MEMBER,
        STAFF,
        REMOVED;

        boolean admitted() {
            return this == MEMBER || this == STAFF;
        }
    }

    private record Route(String path, HandlerMethod handler) {
        /**
         * A route that only workspace staff or an instance admin may call. The guard admits staff, and the role refuses
         * every other reader, so no admitted reader is needed to prove the refusals.
         */
        boolean staffOnly() {
            for (var element : List.<AnnotatedElement>of(handler.getMethod(), handler.getBeanType())) {
                if (AnnotatedElementUtils.hasAnnotation(element, RequireAtLeastWorkspaceAdmin.class)
                        || AnnotatedElementUtils.hasAnnotation(element, RequireWorkspaceOwner.class)) return true;
                var rule = AnnotatedElementUtils.findMergedAnnotation(element, PreAuthorize.class);
                if (rule != null && rule.value().contains("app_admin")) return true;
            }
            return false;
        }
    }

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private ResultRepository results;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private AccountExportRepository exports;

    @Autowired
    private ExportGenerationWorker exportWorker;

    @Autowired
    private OwnerScope ownerScope;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ObjectProvider<McpTool> mcpTools;

    /** Every GET route is probed or listed, and every listed route still exists. */
    @Test
    void shouldProbeOrListEveryGetRoute() {
        var all = routes().stream().map(Route::path).collect(Collectors.toCollection(TreeSet::new));
        var unresolved = routes().stream()
                .filter(route -> !NOT_PROBED.containsKey(route.path()))
                .filter(route -> !resolvable(route, Map.of()))
                .map(Route::path)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(unresolved)
                .as("GET routes with a variable or a required parameter that the sweep cannot fill: probe or list them")
                .isEmpty();
        assertThat(NOT_PROBED.keySet())
                .as("listed routes that no longer exist")
                .allSatisfy(path -> assertThat(all).contains(path));
        assertThat(all.size() - NOT_PROBED.size()).as("probed routes").isGreaterThan(100);
    }

    /**
     * Every MCP tool, the review readers among them, answers only workspace staff, whom the guard admits. A plain
     * member or a removed one never reaches a tool, so the HTTP sweep covers the readers who must not read a team's
     * content.
     */
    @Test
    void shouldServeEveryMcpToolOnlyToWorkspaceStaff() {
        var tools = mcpTools.orderedStream().toList();
        assertThat(tools).as("MCP tools").isNotEmpty();
        for (McpTool tool : tools) {
            Class<?> type = AopUtils.getTargetClass(tool);
            var call = Objects.requireNonNull(ReflectionUtils.findMethod(type, "call", Map.class), type + ".call");
            assertThat(AnnotatedElementUtils.hasAnnotation(call, RequireAtLeastWorkspaceAdmin.class))
                    .as("%s answers only workspace staff", type.getSimpleName())
                    .isTrue();
        }
    }

    @Test
    void shouldServeATeamReviewsContentOnlyToTheReadersThatTheGuardAdmits() {
        var seeded = seed();
        Map<Reader, Set<String>> teamSeen = new EnumMap<>(Reader.class);
        Set<String> twinSeen = new TreeSet<>();
        Set<String> ownSeen = new TreeSet<>();
        Set<String> staffOnly = new TreeSet<>();
        Set<String> probedRoutes = new TreeSet<>();
        List<String> leaks = new ArrayList<>();
        int probed = 0;
        for (Route route : routes()) {
            if (NOT_PROBED.containsKey(route.path())) continue;
            probedRoutes.add(route.path());
            if (route.staffOnly()) staffOnly.add(route.path());
            for (Reader reader : Reader.values()) {
                var values = seeded.values(reader);
                if (!resolvable(route, values)) continue;
                String body = get(fill(route, values), seeded.account(reader));
                probed++;
                if (body.contains(TEAM)) {
                    teamSeen.computeIfAbsent(reader, r -> new TreeSet<>()).add(route.path());
                    if (!reader.admitted()) leaks.add(reader + " " + route.path());
                }
                // The twin is the plain member's own review: they are the reader it is served to.
                if (reader == Reader.PLAIN && body.contains(TWIN)) twinSeen.add(route.path());
                if (reader == Reader.REMOVED && body.contains(OWN)) ownSeen.add(route.path());
            }
        }
        // A route's control: an admitted reader gets the team's marker back, or the plain member their own review's.
        // A route with no control proves nothing about the refused readers, so it is listed instead of probed.
        var controlled = new TreeSet<String>(twinSeen);
        controlled.addAll(teamSeen.getOrDefault(Reader.MEMBER, Set.of()));
        controlled.addAll(teamSeen.getOrDefault(Reader.STAFF, Set.of()));
        var uncontrolled = new TreeSet<>(probedRoutes);
        uncontrolled.removeAll(controlled);
        uncontrolled.removeAll(NO_REVIEW_CONTENT.keySet());
        uncontrolled.removeAll(staffOnly);
        var mislisted = new TreeSet<>(NO_REVIEW_CONTENT.keySet());
        mislisted.retainAll(controlled);
        var unprobedListed = new TreeSet<>(NO_REVIEW_CONTENT.keySet());
        unprobedListed.removeAll(probedRoutes);

        int probes = probed;
        SoftAssertions.assertSoftly(softly -> {
            softly.assertThat(leaks)
                    .as("routes that serve a team's content to a reader the guard refuses")
                    .isEmpty();
            softly.assertThat(uncontrolled)
                    .as("probed routes where no admitted reader gets a marker back: list them NO_REVIEW_CONTENT")
                    .isEmpty();
            softly.assertThat(mislisted)
                    .as("routes listed NO_REVIEW_CONTENT that return a marker: they serve review content")
                    .isEmpty();
            softly.assertThat(unprobedListed)
                    .as("routes listed NO_REVIEW_CONTENT that the sweep does not probe")
                    .isEmpty();
            softly.assertThat(probes).as("probes").isGreaterThan(100);
            softly.assertThat(ownSeen)
                    .as("the removed member's own export holds what the team's review addressed to them")
                    .contains(OWN_EXPORT);
            SHOWN.forEach((reader, routes) -> softly.assertThat(teamSeen.getOrDefault(reader, Set.of()))
                    .as("routes that serve the team's content to %s", reader)
                    .containsAll(routes));
        });
    }

    // --- Routes -------------------------------------------------------------------------------------------------

    /** Every GET route of the API, by its path below the API prefix. */
    private List<Route> routes() {
        Map<String, Route> routes = new LinkedHashMap<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            var methods = info.getMethodsCondition().getMethods();
            if (!methods.isEmpty() && !methods.contains(RequestMethod.GET)) return;
            for (String pattern : info.getPatternValues()) {
                if (!pattern.startsWith(ApiPath.PREFIX + "/")) continue;
                routes.putIfAbsent(
                        pattern.substring(ApiPath.PREFIX.length()),
                        new Route(pattern.substring(ApiPath.PREFIX.length()), handler));
            }
        });
        return List.copyOf(routes.values());
    }

    /** Whether {@code values} fill every path variable and every required parameter of the route. */
    private static boolean resolvable(Route route, Map<String, String> values) {
        var names = new HashSet<String>();
        VARIABLE.matcher(route.path()).results().forEach(match -> names.add(match.group(1)));
        names.addAll(requiredParameters(route));
        // With no values, a route is resolvable when every name is one the seed fills.
        var known = values.isEmpty() ? Seeded.NAMES : values.keySet();
        return known.containsAll(names);
    }

    private static List<String> requiredParameters(Route route) {
        List<String> names = new ArrayList<>();
        for (var parameter : route.handler().getMethodParameters()) {
            var param = parameter.getParameterAnnotation(RequestParam.class);
            if (param == null || !param.required() || !ValueConstants.DEFAULT_NONE.equals(param.defaultValue()))
                continue;
            String name = param.name().isEmpty() ? param.value() : param.name();
            if (name.isEmpty()) name = Objects.requireNonNullElse(parameter.getParameterName(), "");
            names.add(name);
        }
        return names;
    }

    private static String fill(Route route, Map<String, String> values) {
        String path = VARIABLE.matcher(route.path())
                .replaceAll(match -> Objects.requireNonNull(values.get(match.group(1)), match.group(1)));
        var required = requiredParameters(route);
        if (required.isEmpty()) return path;
        return path + "?"
                + required.stream()
                        .map(name -> name + "=" + Objects.requireNonNull(values.get(name), name))
                        .collect(Collectors.joining("&"));
    }

    private String get(String path, long account) {
        return Optional.ofNullable(client.get()
                        .uri(path)
                        .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                        .exchange()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .orElse("");
    }

    // --- Seed ---------------------------------------------------------------------------------------------------

    /** The ids that fill a route for each reader, and the reader's account. */
    private record Seeded(Map<Reader, Long> accounts, Map<String, String> shared, Map<Reader, String> exports) {
        static final Set<String> NAMES = Set.of(
                "workspaceSlug",
                "slug",
                "reviewId",
                "baseline",
                "scanId",
                "resultId",
                "problemId",
                "feedbackId",
                "itemId",
                "teamProjectId",
                "teamId",
                "practiceSlug",
                "groupSlug",
                "id",
                "kind");

        long account(Reader reader) {
            return Objects.requireNonNull(accounts.get(reader));
        }

        Map<String, String> values(Reader reader) {
            var values = new LinkedHashMap<>(shared);
            values.put("id", Objects.requireNonNull(exports.get(reader)));
            return values;
        }
    }

    private Seeded seed() {
        var scenario = data.scenario();
        Workspace course = scenario.workspace();
        long ws = Objects.requireNonNull(course.getId());
        long staff = Objects.requireNonNull(scenario.account().getId());
        long plain = account(course);
        long member = account(course);
        long removed = account(course);

        UUID team = teams.team(course);
        join(ws, team, member);
        join(ws, team, removed);
        long board = teams.teamItem(course, team, "team.board");
        long item = teams.item(course, "team.board", board);
        Instant at = Instant.now().minusSeconds(3600).truncatedTo(ChronoUnit.MICROS);
        // The baseline: the team's earlier review of the same item, so the comparison names the problem.
        UUID baseVersion = teams.version(course, board, removed);
        UUID baseResult = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, baseVersion.toString(), null, at.minusSeconds(600));
        teams.link(course, baseResult, team);
        UUID baseReview = closed(baseResult, at.minusSeconds(600));
        UUID version = teams.version(course, board, member);
        UUID teamResult = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null, at);
        teams.link(course, teamResult, team);
        UUID teamReview = closed(teamResult, at);
        jdbc.update("""
                INSERT INTO problem_lineage(id, workspace_id, result_id, prior_result_id, problem_id, prior_problem_id,
                  comparison, recorded_at)
                SELECT gen_random_uuid(), n.workspace_id, n.result_id, p.result_id, n.id, p.id, 'UNCHANGED', now()
                FROM problem n JOIN problem p ON p.result_id = ? WHERE n.result_id = ?
                """, baseResult, teamResult);
        mark(baseResult, TEAM);
        mark(teamResult, TEAM);
        replica("UPDATE team_item_version SET title = ? WHERE id = ?", TEAM, version);
        replica("UPDATE team_item_version SET title = ? WHERE id = ?", OWN, baseVersion);
        UUID teamFeedback = teamFeedback(teamReview, teamResult, member, TEAM);
        // The removed member was a recipient while in the team: only their own export still holds it.
        teamFeedback(teamReview, teamResult, removed, OWN);
        UUID advice = teams.advice(
                course, team, Objects.requireNonNull(scenario.practice().getId()));
        UUID revision = teams.revision(course, team, advice);
        replica("UPDATE team_advice_revision SET text = ? WHERE id = ?", TEAM, revision);

        // The twin: a person's review of other work, addressed to the plain member.
        var other = data.onOtherWork(scenario);
        var twin = data.result(
                new ReviewIntegrationData.Scenario(
                        course, accounts.findById(plain).orElseThrow(), scenario.practice(), other.item()),
                ResultOutcome.NOT_MET,
                at);
        UUID twinResult = Objects.requireNonNull(twin.getId());
        mark(twinResult, TWIN);
        feedback(Objects.requireNonNull(twin.getReviewId()), twinResult, plain, TWIN);

        // Removed from the team after the review: the guard refuses them now.
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, removed);

        String group = "canary-group";
        Long groupId = jdbc.queryForObject(
                "INSERT INTO practice_group(workspace_id, slug, name) VALUES (?, ?, 'Canary group') RETURNING id",
                Long.class,
                ws,
                group);
        jdbc.update(
                "UPDATE practice SET group_id = ? WHERE workspace_id = ? AND id = ?",
                groupId,
                ws,
                scenario.practice().getId());

        Map<Reader, Long> readers = new EnumMap<>(
                Map.of(Reader.PLAIN, plain, Reader.MEMBER, member, Reader.STAFF, staff, Reader.REMOVED, removed));
        Map<Reader, String> readyExports = new EnumMap<>(Reader.class);
        readers.forEach((reader, account) -> readyExports.put(reader, Long.toString(readyExport(account))));
        Map<String, String> shared = new LinkedHashMap<>();
        shared.put("workspaceSlug", course.getWorkspaceSlug());
        shared.put("slug", course.getWorkspaceSlug());
        shared.put("reviewId", teamReview.toString());
        shared.put("baseline", baseReview.toString());
        shared.put("scanId", teamReview.toString());
        shared.put("resultId", teamResult.toString());
        shared.put("problemId", teams.problemOf(teamResult).toString());
        shared.put("feedbackId", teamFeedback.toString());
        shared.put("itemId", Long.toString(item));
        shared.put("teamProjectId", team.toString());
        shared.put("teamId", team.toString());
        shared.put("practiceSlug", scenario.practice().getSlug());
        shared.put("groupSlug", group);
        shared.put("kind", "REVIEW");
        return new Seeded(readers, shared, readyExports);
    }

    /** Puts {@code marker} in every text column of the result and its problem. */
    private void mark(UUID result, String marker) {
        replica(
                "UPDATE result SET summary = ?, explanation = ?,"
                        + " evidence = CASE WHEN evidence IS NULL THEN NULL ELSE replace(evidence::text, 'changed();', ?)::jsonb END"
                        + " WHERE id = ?",
                marker,
                marker,
                marker,
                result);
        replica(
                "UPDATE problem SET summary = ?, explanation = ?, next_step = ?,"
                        + " citations = CASE WHEN citations IS NULL THEN NULL ELSE replace(citations::text, 'changed();', ?)::jsonb END"
                        + " WHERE result_id = ?",
                marker,
                marker,
                marker,
                marker,
                result);
    }

    /**
     * Delivered feedback of a team review to {@code person}, with {@code marker} as its body. A basis row must name the
     * result's person, and a team result names none, so the piece has no basis row.
     */
    private UUID teamFeedback(UUID review, UUID result, long person, String marker) {
        var basis = results.findById(result).orElseThrow();
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(basis.getRecordedAt());
        jdbc.update(
                "INSERT INTO feedback(id, workspace_id, review_id, item_id, person_account_id, destination, state, body,"
                        + " checks, created_at, delivered_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'ON_WORK', 'DELIVERED', ?, '{}'::jsonb, ?, ?)",
                id,
                basis.getWorkspaceId(),
                review,
                basis.getItemId(),
                person,
                marker,
                at,
                at);
        return id;
    }

    /** Delivered feedback on the work, resting on {@code result}, to its person, with {@code marker} as its body. */
    private UUID feedback(UUID review, UUID result, long person, String marker) {
        var basis = results.findById(result).orElseThrow();
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(basis.getRecordedAt());
        jdbc.update(
                "INSERT INTO feedback(id, workspace_id, review_id, item_id, person_account_id, destination, state, body,"
                        + " checks, created_at, delivered_at)"
                        + " VALUES (?, ?, ?, ?, ?, 'ON_WORK', 'DELIVERED', ?, '{}'::jsonb, ?, ?)",
                id,
                basis.getWorkspaceId(),
                review,
                basis.getItemId(),
                person,
                marker,
                at,
                at);
        jdbc.update(
                "INSERT INTO feedback_basis(id, workspace_id, feedback_id, result_id, person_account_id, ordinal)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?, 0)",
                basis.getWorkspaceId(),
                id,
                result,
                person);
        return id;
    }

    /** An update that the table's guard trigger refuses: written as a fixture, with the triggers off for it alone. */
    private void replica(String sql, Object... args) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = replica");
            jdbc.update(sql, args);
        });
    }

    /** The result's review, closed at {@code at}, with the result as the observation of its one pair. */
    private UUID closed(UUID result, Instant at) {
        UUID review = Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
        jdbc.update(
                "UPDATE review SET sealed_at = ?, completed_at = ?, status = 'COMPLETE' WHERE id = ?",
                Timestamp.from(at),
                Timestamp.from(at.plusSeconds(60)),
                review);
        assertThat(jdbc.update(
                        "UPDATE review_item SET result_id = ?, state = 'JUDGED' WHERE review_id = ?", result, review))
                .isOne();
        return review;
    }

    private long account(Workspace workspace) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(workspace, id, WorkspaceRole.MEMBER);
        return id;
    }

    private void join(long ws, UUID team, long account) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                ws,
                team,
                account,
                Timestamp.from(Instant.now().minusSeconds(86_400)));
    }

    /** A ready data export of the account, so each reader probes the download of their own. */
    private long readyExport(long account) {
        long exportId = Objects.requireNonNull(transactions.execute(status -> {
            ownerScope.ofJob(account);
            return exports.save(new AccountExport(account)).getId();
        }));
        exportWorker.generate(exportId, account);
        return exportId;
    }
}
