package de.tum.cit.aet.hephaestus.workspaces.isolation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HostSessions;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineClientModels;
import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineTokenClient;
import de.tum.cit.aet.hephaestus.connections.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.workspaces.isolation.RouteCases.Case;
import de.tum.cit.aet.hephaestus.workspaces.isolation.RouteInputs.Input;
import de.tum.cit.aet.hephaestus.workspaces.isolation.RouteInputs.Place;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * No route of a workspace reads, changes or admits a record of another workspace (ADR 0084 rule 9). Its readers own
 * both workspaces, so a refusal comes from the query of the record and never from a missing role.
 *
 * <ul>
 *   <li>Each input that can name a record is probed with the caller's own id, with the id of the same record in the
 *       other workspace, and with an id that names nothing. The last two answers are the same.
 *   <li>Neither changes a row outside the workspace, or leaves the other workspace's id in one of its rows.
 *   <li>No answer to the workspace's own requests holds a text or an id of the other workspace.
 *   <li>A member of the other workspace alone gets the answer for a workspace that does not exist.
 * </ul>
 *
 * The routes and their inputs come from the running application. A new route, or a new input of one, fails the
 * inventory until {@link RouteCases} says what it names.
 */
@Tag("integration")
// What is off by default would leave routes out of the inventory, or answer them all alike.
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://outline.example",
            "hephaestus.public-activity.enabled=true"
        })
class WorkspaceRouteIsolationIntegrationTest extends WorkspaceRouteFixture {
    private static final String W = "/workspaces/{workspaceSlug}";
    private static final String UNKNOWN_SLUG = WorkspaceTwins.unknownOf(SLUG);
    private static final Pattern VARIABLE = Pattern.compile("\\{\\*?(\\w+)}");
    private static final Pattern HOST_PATH = Pattern.compile("/(workspaces/[^/]+/)?host/.*");
    private static final Pattern TIME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T[\\d:.]+(Z|[+-]\\d{2}:\\d{2})");

    /** A part of the API that one test covers, so that a failure names it. */
    enum Area {
        WORKSPACE,
        CONNECTIONS,
        MODELS,
        PRACTICES,
        REVIEWS,
        TEAMS,
        CONVERSATION,
        OUTSIDE;

        static Area of(Route route) {
            if (!route.path().startsWith(W)) return OUTSIDE;
            String rest = route.path().substring(W.length());
            return switch (rest.isEmpty() ? "" : rest.substring(1).split("/", 2)[0]) {
                case "connections", "integrations", "outline", "slack", "sync", "repositories", "token" -> CONNECTIONS;
                case "llm", "model-assignments" -> MODELS;
                case "practice-groups",
                        "practice-drafts",
                        "practice-catalog",
                        "practice-repository",
                        "practice-trials" -> PRACTICES;
                case "practices", "practice-profile" -> REVIEWS;
                case "reviews", "team-projects", "admin", "host" -> TEAMS;
                case "conversation", "support-shares" -> CONVERSATION;
                default -> WORKSPACE;
            };
        }
    }

    /** A handler by its method and its path below the API prefix. */
    private record Route(HttpMethod method, String path, HandlerMethod handler) {
        /** As {@link RouteCases} writes it. */
        String name() {
            return method + " " + (path.startsWith(W) ? path.substring(W.length()) : "/" + path);
        }
    }

    private record Request(
            HttpMethod method, String path, @Nullable String body, Map<String, String> headers, String token) {}

    private record Answer(int status, String body) {
        String start() {
            return status + " "
                    + body.substring(0, Math.min(300, body.length())).replace('\n', ' ');
        }
    }

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Autowired
    private HostSessions hostSessions;

    @Autowired
    private List<CacheManager> caches;

    /**
     * The source check cannot vouch for a fixture's sources, so it would withhold every text and hide a leak. Here it
     * permits every result, those of the other workspace too, which leaves each route's own query as the only filter.
     */
    @MockitoBean
    private EvidenceAuthorization evidence;

    @MockitoBean
    private HistoryCustodyQuery custody;

    @MockitoBean
    private OutlineTokenClient outlineTokens;

    @MockitoBean
    private OutlineContentClient outlineContent;

    @MockitoBean
    private ReviewAttemptGuard attempts;

    private final Map<Long, String> hostTokens = new HashMap<>();
    private final List<String> failures = new ArrayList<>();

    /** The routes that kept an id of the other workspace, of those that {@link RouteCases#KEEPS_THE_ID} lists. */
    private final Set<String> kept = new TreeSet<>();

    @BeforeEach
    void permitEveryResult() {
        doAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()))
                .when(evidence)
                .permitsAll(anyLong(), anyCollection(), any());
        doAnswer(call -> true).when(evidence).permits(anyLong(), any(), any());
        doAnswer(call -> call.<Collection<Result>>getArgument(1).stream()
                        .map(Result::getId)
                        .collect(Collectors.toSet()))
                .when(evidence)
                .permitsForNewDelivery(anyLong(), anyCollection(), any());
        doAnswer(call -> call.<Supplier<?>>getArgument(1).get()).when(evidence).asOneRead(anyLong(), any());
        doAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)))
                .when(custody)
                .find(anyLong(), anyList());
        doAnswer(call -> call.<Collection<UUID>>getArgument(1).stream()
                        .collect(Collectors.toMap(
                                job -> job,
                                job -> new HistoryCustody(true, false, List.of(), List.of(), List.of(job)))))
                .when(custody)
                .findEach(anyLong(), anyCollection());
    }

    /** Outline, which accepts every key and holds one collection for each workspace. */
    @BeforeEach
    void answerForOutline() {
        doReturn(new OutlineIdentity(WorkspaceTwins.MARKER + "-outline", "Outline", "outline-user"))
                .when(outlineTokens)
                .validateToken(anyString(), anyString());
        doAnswer(call -> collections(call.getArgument(1)))
                .when(outlineContent)
                .listCollections(anyString(), anyString());
        doAnswer(call -> collections(call.getArgument(1)))
                .when(outlineContent)
                .listCollections(anyString(), anyString(), anyInt());
    }

    private List<OutlineCollectionModel> collections(String key) {
        UnaryOperator<String> held = key.equals(TWIN_KEY) ? WorkspaceTwins::twinOf : UnaryOperator.identity();
        String id = held.apply(facts.getOrDefault("collection", "none"));
        return List.of(OutlineClientModels.collection(id, held.apply("Amberlynx handbook"), "col1", null, null, null));
    }

    // --- Inventory --------------------------------------------------------------------------------------------------

    @Test
    void shouldKnowWhatEveryInputOfAWorkspaceRouteNamesWhenARouteOrAnInputIsNew() {
        Set<String> used = new TreeSet<>();
        Set<String> listed = new TreeSet<>();
        for (Route route : routes()) {
            String name = route.name();
            if (RouteCases.NOT_SENT.containsKey(name)) {
                listed.add(name);
                continue;
            }
            var inputs = RouteInputs.of(route.handler());
            boolean cased = !RouteCases.of(name).isEmpty();
            if (!route.path().startsWith(W) && !cased) {
                boolean takesAWorkspace = takesAWorkspace(route, inputs);
                boolean open = takesAWorkspace;
                for (Input input : inputs) {
                    String reason = noId(name, input);
                    if (reason == null) open = true;
                    else used.add(reason);
                }
                if (!open) continue;
                String prefix = RouteCases.OF_NO_WORKSPACE.keySet().stream()
                        .filter(start -> route.path().startsWith(start))
                        .findFirst()
                        .orElse("");
                if (takesAWorkspace || prefix.isEmpty())
                    failures.add("%s takes %s: does any of them name a workspace or a record of one?"
                            .formatted(name, names(inputs)));
                if (!prefix.isEmpty()) listed.add(prefix);
                continue;
            }
            var cases = cases(route);
            if (cases.isEmpty())
                failures.add(name + " needs a value that its inputs do not name, and has no case in RouteCases");
            for (Input input : inputs) {
                // The workspace itself, which the stranger's test asks for.
                if (input.equals(new Input(Place.PATH, "workspaceSlug"))) continue;
                String reason = noId(route.name(), input);
                if (reason != null) {
                    used.add(reason);
                    continue;
                }
                if (!cases.isEmpty()
                        && cases.stream().noneMatch(one -> sites(one).contains(input)))
                    failures.add(
                            "%s: what does %s name? Give it a case or a reason in RouteCases".formatted(name, input));
            }
        }
        var known = routes().stream().map(Route::name).collect(Collectors.toSet());
        RouteCases.routes().stream()
                .filter(name -> !known.contains(name))
                .forEach(name -> failures.add(name + " has a case and is no route"));
        stale(RouteCases.NO_IDS.keySet(), used);
        stale(RouteCases.NOTHING_TO_SEE.keySet(), known);
        stale(RouteCases.KEEPS_THE_ID.keySet(), known);
        Set<String> expected = new TreeSet<>(RouteCases.NOT_SENT.keySet());
        expected.addAll(RouteCases.OF_NO_WORKSPACE.keySet());
        stale(expected, listed);
        finish();
    }

    /** Whether the path or an input of a route outside the workspace path says that it takes a workspace. */
    private static boolean takesAWorkspace(Route route, List<Input> inputs) {
        if (route.path().startsWith("/admin/")) return false;
        return route.path().contains("/workspaces/{")
                || inputs.stream()
                        .filter(input -> noId(route.name(), input) == null)
                        .anyMatch(input -> input.name().toLowerCase(Locale.ROOT).contains("workspace"));
    }

    private void stale(Set<String> entries, Set<String> used) {
        entries.stream()
                .filter(entry -> !used.contains(entry))
                .forEach(entry -> failures.add("RouteCases lists " + entry + ", which matches nothing"));
    }

    private static String names(List<Input> inputs) {
        return inputs.stream().map(Input::name).collect(Collectors.joining(", "));
    }

    /** The entry that says why the input names no record, or null when it can name one. */
    private static @Nullable String noId(String route, Input input) {
        String own = route + "#" + input.name();
        if (RouteCases.NO_IDS.containsKey(own)) return own;
        if (RouteCases.NO_IDS.containsKey(input.name())) return input.name();
        return RouteCases.NO_IDS.keySet().stream()
                .filter(entry -> entry.endsWith("*") && input.name().startsWith(entry.substring(0, entry.length() - 1)))
                .findFirst()
                .orElse(null);
    }

    /** Every route of the API. */
    private List<Route> routes() {
        List<Route> routes = new ArrayList<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            for (String pattern : info.getPatternValues()) {
                if (!pattern.startsWith(ApiPath.PREFIX + "/")) continue;
                for (var method : info.getMethodsCondition().getMethods())
                    routes.add(new Route(method.asHttpMethod(), pattern.substring(ApiPath.PREFIX.length()), handler));
            }
        });
        return routes.stream().distinct().toList();
    }

    // --- Cases ------------------------------------------------------------------------------------------------------

    /**
     * The requests of a route: its cases, each with every path variable filled, and for a read one more for each query
     * parameter that names a record and that no case sends.
     */
    private List<Case> cases(Route route) {
        String name = route.name();
        var inputs = RouteInputs.of(route.handler());
        List<Case> cases = new ArrayList<>(RouteCases.of(name));
        var required = RouteInputs.required(route.handler());
        if (cases.isEmpty()) {
            if (inputs.stream().anyMatch(input -> input.place() == Place.BODY)) return List.of();
            var bare = RouteCases.on(name);
            for (String input : required) {
                String kind = RouteCases.KINDS.get(input);
                if (kind == null) return List.of();
                bare = bare.with(input, "${" + kind + "}");
            }
            cases.add(bare);
        }
        cases.replaceAll(one -> withPath(route, one));
        if (!route.method().equals(HttpMethod.GET)) return List.copyOf(cases);

        var variables = variables(route);
        Map<String, String> path = new LinkedHashMap<>(cases.getFirst().values());
        path.keySet().retainAll(variables);
        var plain = RouteCases.on(name);
        for (var value : path.entrySet()) plain = plain.with(value.getKey(), value.getValue());
        for (String input : required)
            if (RouteCases.KINDS.containsKey(input))
                plain = plain.with(input, "${" + RouteCases.KINDS.get(input) + "}");
        boolean complete = plain.values().keySet().containsAll(required);
        if (complete && cases.stream().allMatch(one -> one.values().size() > path.size())) cases.addFirst(plain);
        for (Input input : inputs) {
            if (input.place() != Place.QUERY || noId(route.name(), input) != null || !complete) continue;
            if (cases.stream().anyMatch(one -> one.values().containsKey(input.name()))) continue;
            String kind = RouteCases.KINDS.get(input.name());
            if (kind != null) cases.add(plain.with(input.name(), "${" + kind + "}"));
        }
        return List.copyOf(cases);
    }

    private static List<String> variables(Route route) {
        return VARIABLE.matcher(route.path())
                .results()
                .map(match -> match.group(1))
                .filter(name -> !name.equals("workspaceSlug"))
                .toList();
    }

    private static Case withPath(Route route, Case one) {
        for (String name : variables(route)) {
            String kind = RouteCases.KINDS.get(name);
            if (!one.values().containsKey(name) && kind != null) one = one.with(name, "${" + kind + "}");
        }
        return one;
    }

    /** The inputs of the case whose value names a record. */
    private Set<Input> sites(Case one) {
        Set<Input> sites = new LinkedHashSet<>();
        var variables = VARIABLE.matcher(one.route())
                .results()
                .map(match -> match.group(1))
                .toList();
        one.values().forEach((name, value) -> {
            if (namesARecord(value)) sites.add(new Input(variables.contains(name) ? Place.PATH : Place.QUERY, name));
        });
        String body = one.body();
        if (body != null)
            leaves("", body(body), (name, value) -> {
                if (namesARecord(value)) sites.add(new Input(Place.BODY, name));
                return value;
            });
        sites.removeIf(site -> noId(one.route(), site) != null);
        return sites;
    }

    private static boolean namesARecord(String template) {
        String rest = template.replace("${new}", "").replace("${workspace}", "");
        for (String text : RouteCases.TEXTS) rest = rest.replace("${" + text + "}", "");
        return rest.contains("${");
    }

    /** The template of a JSON body with its texts filled in and its ids left as they are named. */
    private JsonNode body(String template) {
        String filled = json(template);
        for (var text : texts.entrySet()) {
            // A text that is JSON itself stands for a whole value, any other for the inside of a string.
            filled = filled.replace("${" + text.getKey() + "}", text.getValue());
        }
        // The inventory has no seed, so a text that is a whole value may still be missing.
        return json.readTree(filled.replaceAll("(?<=[:,\\[])\\$\\{\\w+}", "{}"));
    }

    private interface Leaf {
        String value(String name, String text);
    }

    /**
     * Gives each text of the tree to {@code leaf} by its dotted name, and writes back what it returns. The key of a map
     * can name a record too: it goes by the name of the map.
     */
    private JsonNode leaves(String name, JsonNode node, Leaf leaf) {
        if (node.isObject()) {
            var object = json.createObjectNode();
            node.properties().forEach(property -> {
                String key = property.getKey();
                boolean record = namesARecord(key);
                String below = record ? name : name.isEmpty() ? key : name + "." + key;
                object.set(record ? leaf.value(name, key) : key, leaves(below, property.getValue(), leaf));
            });
            return object;
        }
        if (node.isArray()) {
            var array = json.createArrayNode();
            node.forEach(element -> array.add(leaves(name, element, leaf)));
            return array;
        }
        return node.isString() ? JsonNodeFactory.instance.stringNode(leaf.value(name, node.asString())) : node;
    }

    /** The owner's request in the workspace {@code slug}, with the ids at {@code probed} changed by {@code change}. */
    private Request request(
            Route route, Case one, String slug, long account, Set<Input> probed, UnaryOperator<String> change) {
        Map<String, String> path = new LinkedHashMap<>();
        path.put("workspaceSlug", slug);
        var query = UriComponentsBuilder.newInstance();
        var variables = variables(route);
        one.values().forEach((name, template) -> {
            boolean inPath = variables.contains(name);
            String value = fill(template);
            if (probed.contains(new Input(inPath ? Place.PATH : Place.QUERY, name))) value = change.apply(value);
            // A route outside the workspace prefix names its workspace by the variable of its own.
            else if (inPath && template.equals("${workspace}")) value = slug;
            if (inPath) path.put(name, value);
            else query.queryParam(name, value);
        });
        var uri = UriComponentsBuilder.fromPath(route.path())
                .queryParams(query.build().getQueryParams())
                .buildAndExpand(path)
                .toUriString();
        String template = one.body();
        String body = template == null
                ? null
                : leaves("", body(template), (name, text) -> {
                            String value = fill(text);
                            return namesARecord(text) && probed.contains(new Input(Place.BODY, name))
                                    ? change.apply(value)
                                    : value;
                        })
                        .toString();
        Map<String, String> headers = new TreeMap<>();
        headers.put("Idempotency-Key", UUID.randomUUID().toString());
        one.headers().forEach((name, value) -> headers.put(name, versionTag(value)));
        String token = one.instanceAdmin() && account == owner
                ? adminToken(instanceAdmin)
                : HOST_PATH.matcher(uri).matches() ? hostToken(account) : token(account);
        return new Request(route.method(), uri, body, headers, token);
    }

    /** The version that {@code If-Match} names: read from the record, or known from its creation. */
    private String versionTag(String source) {
        if (!source.startsWith("GET ")) {
            String version = fill(source);
            return version.startsWith("\"") ? version : '"' + version + '"';
        }
        var tag = client.get()
                .uri("/workspaces/" + SLUG + fill(source.substring(4)))
                .headers(headers -> headers.setBearerAuth(token(owner)))
                .exchange()
                .expectBody(String.class)
                .returnResult()
                .getResponseHeaders()
                .getETag();
        return Objects.requireNonNullElse(tag, "\"none\"");
    }

    private String hostToken(long account) {
        return hostTokens.computeIfAbsent(
                account,
                holder -> hostSessions
                        .open(holder, InstalledClientKind.FIGMA_PLUGIN, "Figma", null)
                        .orElseThrow()
                        .accessToken());
    }

    private void prepare(Case one) {
        String given = one.given();
        if (given != null) jdbc.update(fill(given));
    }

    private Answer send(Request request) {
        var sent = client.method(request.method()).uri(request.path()).headers(headers -> {
            headers.setBearerAuth(request.token());
            headers.setAccept(List.of(MediaType.ALL));
            request.headers().forEach(headers::set);
        });
        String body = request.body();
        var result = (body == null
                        ? sent
                        : sent.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                .bodyValue(body))
                .exchange()
                .expectBody(String.class)
                .returnResult();
        return new Answer(result.getStatus().value(), Objects.requireNonNullElse(result.getResponseBody(), ""));
    }

    /** The answer without what names the request itself: its path, its id, its time, and the value that it asked for. */
    private Answer comparable(Answer answer, Collection<String> sent) {
        String body = answer.body();
        if (body.startsWith("{") && json.readTree(body) instanceof ObjectNode object) {
            object.remove(List.of("instance", "requestId"));
            body = object.toString();
        }
        for (String value : sent) body = body.replace(value, "<sent>");
        body = twins().withoutNewIds(TIME.matcher(body).replaceAll("<time>"));
        return new Answer(answer.status(), body);
    }

    // --- Sweep ------------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource
    void shouldAnswerForARecordOfAnotherWorkspaceAsForAnUnknownOneWhenTheCallerOwnsBoth(Area area) {
        begin();
        for (Route route : routes()) {
            if (Area.of(route) != area || RouteCases.NOT_SENT.containsKey(route.name())) continue;
            if (area == Area.OUTSIDE && RouteCases.of(route.name()).isEmpty()) continue;
            boolean seen = false;
            for (Case one : cases(route)) seen |= sweep(route, one);
            boolean read = route.method().equals(HttpMethod.GET);
            if (read && !seen && !RouteCases.NOTHING_TO_SEE.containsKey(route.name()))
                failures.add(route.name() + " shows nothing of the workspace, so the sweep would not see a leak");
            if (seen && RouteCases.NOTHING_TO_SEE.containsKey(route.name()))
                failures.add(route.name() + " shows the workspace's records and is listed NOTHING_TO_SEE");
            if (RouteCases.KEEPS_THE_ID.containsKey(route.name()) && !kept.contains(route.name()))
                failures.add(route.name() + " keeps no id of the other workspace and is listed KEEPS_THE_ID");
        }
        finish();
    }

    /** The seed, and the sign-ins that the requests use: made later, they would be a change of the first request. */
    private void begin() {
        // Each test counts its ids from the same number, so a cache may hold a row of the last test under an id of
        // this.
        forgetCachedRows();
        seedTwins();
        hostToken(owner);
        hostToken(stranger);
        twins().remember();
    }

    /** Sends every request of the case. Returns whether an answer showed a record or a text of the workspace. */
    private boolean sweep(Route route, Case one) {
        String label = one.route() + " " + one.values() + (one.body() == null ? "" : " " + one.body());
        try {
            var sites = sites(one);
            List<Probe> unknowns = new ArrayList<>();
            List<Set<Input>> probes = new ArrayList<>();
            sites.forEach(site -> probes.add(Set.of(site)));
            if (sites.size() > 1) probes.add(sites);
            for (Set<Input> probed : probes) {
                Probe foreign = probe(route, one, probed, WorkspaceTwins::twinOf, label);
                Probe unknown = probe(route, one, probed, WorkspaceTwins::unknownOf, label);
                unknowns.add(unknown);
                if (!foreign.answer().equals(unknown.answer()))
                    failures.add("%s%n  %s of the other workspace: %s%n  an unknown one: %s"
                            .formatted(
                                    label,
                                    probed,
                                    foreign.answer().start(),
                                    unknown.answer().start()));
                // A name that the request gives to a new record is stored whether or not it names one elsewhere.
                foreign.named().forEach((table, rows) -> {
                    if (unknown.named().containsKey(table)) return;
                    if (RouteCases.KEEPS_THE_ID.containsKey(one.route())) kept.add(one.route());
                    else
                        failures.add("%s%n  %s left the other workspace's id in %s: %s"
                                .formatted(label, probed, table, start(rows)));
                });
            }
            prepare(one);
            Answer own = send(request(route, one, SLUG, owner, Set.of(), UnaryOperator.identity()));
            Integer refusal = one.status();
            if (refusal == null ? own.status() / 100 != 2 : own.status() != refusal)
                failures.add("%s%n  the owner's own request: %s".formatted(label, own.start()));
            for (Probe unknown : unknowns) {
                // Without the value that it asked for: an answer that only repeats it proves nothing.
                boolean same = comparable(own, unknown.own()).equals(unknown.answer());
                boolean listed =
                        unknown.probed().stream().allMatch(input -> one.alike().containsKey(input.name()));
                if (same && !listed)
                    failures.add("%s%n  the own %s gets the answer for an unknown one: %s"
                            .formatted(label, unknown.probed(), own.start()));
                if (!same && listed)
                    failures.add("%s%n  the own %s gets an answer of its own and is listed as alike: %s"
                            .formatted(label, unknown.probed(), own.start()));
            }
            var leaked = twins().twinContent(own.body());
            if (!leaked.isEmpty())
                failures.add("%s%n  the own answer holds %s of the other workspace: %s"
                        .formatted(label, leaked, own.start()));
            var changes = settle(label, "the owner's own request", List.of());
            changes.traces()
                    .forEach((table, rows) -> failures.add(
                            "%s%n  left the other workspace's id in %s: %s".formatted(label, table, start(rows))));
            if (route.method().equals(HttpMethod.GET)) twinLives(route, one, own, label);
            return own.status() / 100 == 2 && twins().holdsOwnContent(own.body());
        } catch (RuntimeException e) {
            failures.add("%s%n  could not be sent: %s".formatted(label, e));
            twins().takeBack(List.of());
            return false;
        }
    }

    /**
     * What a request for another record got.
     *
     * @param own the workspace's own values in the place of the probed ones
     * @param named the new rows of the workspace that name the other record, by table
     */
    private record Probe(Set<Input> probed, List<String> own, Answer answer, Map<String, List<String>> named) {}

    private Probe probe(Route route, Case one, Set<Input> probed, UnaryOperator<String> change, String label) {
        List<String> sent = new ArrayList<>();
        List<String> replaced = new ArrayList<>();
        prepare(one);
        Request request = request(route, one, SLUG, owner, probed, own -> {
            String changed = change.apply(own);
            if (changed.equals(own)) throw new IllegalStateException(own + " is the same in both workspaces");
            sent.add(changed);
            replaced.add(own);
            return changed;
        });
        Answer answer = comparable(send(request), sent);
        return new Probe(
                probed,
                replaced,
                answer,
                settle(label, probed + " = " + sent, sent).traces());
    }

    /** The other workspace is as it was. Then the next request finds the same rows. */
    private WorkspaceTwins.Changes settle(String label, String request, Collection<String> sent) {
        var changes = twins().takeBack(sent);
        changes.outside()
                .forEach((table, rows) -> failures.add(
                        "%s%n  %s changed %s outside the workspace: %s".formatted(label, request, table, start(rows))));
        if (changes.any()) forgetCachedRows();
        return changes;
    }

    private void forgetCachedRows() {
        for (CacheManager manager : caches)
            for (String name : manager.getCacheNames())
                Objects.requireNonNull(manager.getCache(name)).clear();
    }

    private static String start(List<String> rows) {
        return rows.stream()
                .limit(4)
                .map(row -> row.substring(0, Math.min(400, row.length())))
                .collect(Collectors.joining(" | "));
    }

    /** The probed ids are those of living records, and the other workspace has something to leak in this read. */
    private void twinLives(Route route, Case one, Answer own, String label) {
        Answer twin = send(request(route, one, WorkspaceTwins.twinOf(SLUG), owner, sites(one), WorkspaceTwins::twinOf));
        if (twin.status() != own.status())
            failures.add("%s%n  the same read in the other workspace: %s".formatted(label, twin.start()));
        else if (own.status() / 100 == 2
                && twins().holdsOwnContent(own.body())
                && twins().twinContent(twin.body()).isEmpty())
            failures.add("%s%n  the same read in the other workspace shows nothing of it: %s"
                    .formatted(label, twin.start()));
    }

    // --- Stranger ---------------------------------------------------------------------------------------------------

    @Test
    void shouldAnswerAMemberOfAnotherWorkspaceAsForAWorkspaceThatDoesNotExist() {
        begin();
        for (Route route : routes()) {
            boolean outside = !route.path().startsWith(W);
            if (RouteCases.NOT_SENT.containsKey(route.name())) continue;
            // Anyone may know that a workspace publishes its activity, and read it.
            if (route.path().startsWith("/public/") || route.path().startsWith("/user/public-activity/")) continue;
            if (outside && RouteCases.of(route.name()).isEmpty()) continue;
            var cases = cases(route);
            if (cases.isEmpty()) continue;
            Case one = cases.getFirst();
            try {
                Answer hidden = send(request(route, one, SLUG, stranger, Set.of(), UnaryOperator.identity()));
                Answer absent = send(request(route, one, UNKNOWN_SLUG, stranger, Set.of(), UnaryOperator.identity()));
                if (!comparable(hidden, List.of(SLUG)).equals(comparable(absent, List.of(UNKNOWN_SLUG))))
                    failures.add("%s%n  the workspace: %s%n  no workspace: %s"
                            .formatted(route.name(), hidden.start(), absent.start()));
                if (hidden.status() / 100 == 2) failures.add(route.name() + " serves a stranger: " + hidden.start());
            } catch (RuntimeException e) {
                failures.add("%s%n  could not be sent: %s".formatted(route.name(), e));
            }
        }
        finish();
    }

    /** Fails with everything found, so that one run shows it all. */
    private void finish() {
        // The sweep does not judge audit rows. A probe that finds no record, and a write that changes nothing, leave
        // none, and the check cannot tell them from a write that forgot its row.
        AuditedRequestCheck.reset();
        assertThat(failures).as("%d findings of the sweep", failures.size()).isEmpty();
    }
}
