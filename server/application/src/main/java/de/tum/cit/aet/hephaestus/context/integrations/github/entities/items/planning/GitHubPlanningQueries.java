package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning;

import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A failed or partial connection never supplies a replacement set. */
public final class GitHubPlanningQueries {
    private static final String TOPICS = """
            query DiscussionTopics($owner: String!, $name: String!, $after: String) {
              repository(owner: $owner, name: $name) {
                databaseId hasDiscussionsEnabled
                discussions(first: 50, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor }
                  nodes {
                    id number title body url createdAt updatedAt closed
                    author { ... on User { databaseId } }
                    category { id name isAnswerable }
                    labels(first: 50) { totalCount pageInfo { hasNextPage endCursor } nodes { id name color } }
                    answer { id } answerChosenAt answerChosenBy { ... on User { databaseId } }
                  }
                }
              }
            }
            """;
    private static final String LABELS = """
            query DiscussionLabels($id: ID!, $after: String) {
              node(id: $id) { ... on Discussion {
                id updatedAt labels(first: 100, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor } nodes { id name color }
                }
              } }
            }
            """;
    private static final String COMMENTS = """
            query DiscussionComments($id: ID!, $after: String) {
              node(id: $id) { ... on Discussion {
                id updatedAt comments(first: 100, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor }
                  nodes { id body url createdAt updatedAt isMinimized deletedAt author { ... on User { databaseId } }
                    replies(first: 1) { totalCount }
                  }
                }
              } }
            }
            """;
    private static final String REPLIES = """
            query DiscussionReplies($id: ID!, $after: String) {
              node(id: $id) { ... on DiscussionComment {
                id updatedAt replies(first: 100, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor }
                  nodes { id body url createdAt updatedAt isMinimized deletedAt author { ... on User { databaseId } }
                    replyTo { id }
                  }
                }
              } }
            }
            """;
    private static final String PROJECTS = """
            query OrganizationProjects($login: String!, $after: String) {
              organization(login: $login) {
                id projectsV2(first: 50, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor }
                  nodes { id public updatedAt owner { ... on Organization { id login } } }
                }
              }
            }
            """;
    private static final String FIELDS = """
            query ProjectFields($id: ID!, $after: String) {
              node(id: $id) { ... on ProjectV2 {
                id updatedAt public fields(first: 100, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor }
                  nodes {
                    ... on ProjectV2FieldCommon { id name dataType }
                    ... on ProjectV2Field { issueField { ... on Node { id } } }
                    ... on ProjectV2SingleSelectField { issueField { ... on Node { id } } options { id name } }
                    ... on ProjectV2MultiSelectField { issueField { ... on Node { id } } multiSelectOptions { id name } }
                    ... on ProjectV2IterationField { configuration {
                      iterations { id title startDate duration } completedIterations { id title startDate duration }
                    } }
                  }
                }
              } }
            }
            """;
    private static final String UPDATES = """
            query ProjectUpdates($id: ID!, $after: String) {
              node(id: $id) { ... on ProjectV2 {
                id updatedAt public statusUpdates(first: 100, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor }
                  nodes { id status body startDate targetDate createdAt updatedAt creator { ... on User { databaseId } } }
                }
              } }
            }
            """;
    private static final String ITEMS = """
            query ProjectMembership($id: ID!, $after: String, $details: Boolean! = false) {
              node(id: $id) { ... on ProjectV2 {
                id updatedAt public
                ... @include(if: $details) {
                  owner { ... on Organization { id login } }
                  number title shortDescription readme url createdAt closed creator { ... on User { databaseId } }
                }
                items(first: 100, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor }
                  nodes {
                    id type updatedAt isArchived
                    content { ... on PullRequest { id } ... on Issue { id } }
                  }
                }
              } }
            }
            """;
    private static final String VALUES = """
            query ProjectValues($id: ID!, $after: String) {
              node(id: $id) { ... on ProjectV2Item {
                id updatedAt fieldValues(first: 100, after: $after) {
                  totalCount pageInfo { hasNextPage endCursor }
                  nodes {
                    __typename
                    ... on ProjectV2ItemFieldValueCommon {
                      id updatedAt creator { ... on User { databaseId } }
                      field { ... on ProjectV2FieldCommon { id dataType } }
                    }
                    ... on ProjectV2ItemFieldDateValue { date }
                    ... on ProjectV2ItemFieldNumberValue { number }
                    ... on ProjectV2ItemFieldTextValue { text }
                    ... on ProjectV2ItemFieldIterationValue { iterationId }
                    ... on ProjectV2ItemFieldSingleSelectValue { optionId }
                    ... on ProjectV2ItemFieldMultiSelectValue { options { id } }
                  }
                }
              } }
            }
            """;

    private static final String VIEW = """
            query ProjectView($id: ID!, $number: Int!) {
              node(id: $id) {
                ... on ProjectV2 { id public view(number: $number) { id number name filter layout } }
              }
            }
            """;

    interface Request {
        JsonNode read(String document, Map<String, Object> variables);
    }

    private final Request request;

    GitHubPlanningQueries(Request request) {
        this.request = request;
    }

    public GitHubPlanningQueries(
            HttpGraphQlClient client, @Nullable SyncExecutionHandle handle, @Nullable String repository) {
        this((document, variables) -> {
            if (handle != null && handle.stopsHere()) throw new IllegalStateException("Sync cancelled");
            var request = client.document(document);
            variables.forEach(request::variable);
            var reply = Objects.requireNonNull(request.execute().block(Duration.ofSeconds(35)));
            if (handle != null) {
                handle.progress(
                        null,
                        null,
                        repository == null
                                ? SyncProgress.of(SyncPhase.ORGANIZATION, "Reading GitHub Projects")
                                : SyncProgress.of(SyncPhase.REPOSITORIES, "Reading Discussions in " + repository));
            }
            if (!reply.isValid() || !reply.getErrors().isEmpty()) throw incomplete();
            // The application mapper drops null map values. A null answer differs from a missing field.
            return JsonMapper.shared().valueToTree(reply.getData());
        });
    }

    public record Topic(JsonNode topic, List<JsonNode> comments, List<JsonNode> labels) {}

    public record Entry(JsonNode item, List<JsonNode> fields) {}

    public record Plan(JsonNode project, List<JsonNode> fields, List<Entry> items, List<JsonNode> updates) {}

    public List<Topic> discussions(String path, long repository) {
        String[] parts = path.split("/", -1);
        if (parts.length != 2) throw incomplete();
        var topics = pages(TOPICS, Map.of("owner", parts[0], "name", parts[1]), "repository", "discussions", root -> {
            if (root.path("databaseId").asLong(-1) != repository) throw incomplete();
            return flag(root, "hasDiscussionsEnabled");
        });
        var result = new ArrayList<Topic>();
        for (var topic : topics) {
            var comments = new ArrayList<JsonNode>();
            for (var comment : children(topic, COMMENTS, "comments")) {
                if (hidden(comment)) continue;
                comments.add(comment);
                int count = comment.path("replies").path("totalCount").asInt(-1);
                if (count < 0) throw incomplete();
                if (count == 0) continue;
                var replies = children(comment, REPLIES, "replies");
                if (count != replies.size()) throw incomplete();
                for (var reply : replies) {
                    if (!id(reply.path("replyTo")).equals(id(comment))) throw incomplete();
                    if (!hidden(reply)) comments.add(reply);
                }
            }
            var labels = topic.path("labels");
            result.add(new Topic(topic, comments, labels.isNull() ? List.of() : children(topic, LABELS, "labels")));
        }
        return result;
    }

    private static boolean hidden(JsonNode comment) {
        return flag(comment, "isMinimized") && comment.path("deletedAt").isNull();
    }

    Optional<GitHubPlanningViews.View> view(String project, int number) {
        var node = request.read(VIEW, Map.of("id", project, "number", number)).path("node");
        if (node.isNull() || !project.equals(id(node)) || !flag(node, "public")) return Optional.empty();
        var view = node.path("view");
        if (view.isNull() || view.path("number").asInt(-1) != number) return Optional.empty();
        return Optional.of(new GitHubPlanningViews.View(
                id(view), text(view, "name"), text(view, "layout"), optional(view, "filter")));
    }

    public record Projects(List<JsonNode> visible, int privateCount) {}

    public Projects projects(String login) {
        var owners = new HashSet<String>();
        var projects = pages(PROJECTS, Map.of("login", login), "organization", "projectsV2", root -> {
            owners.add(id(root));
            if (owners.size() != 1) throw incomplete();
            return true;
        });
        var visible = new ArrayList<JsonNode>();
        for (var project : projects) {
            if (!flag(project, "public")) continue;
            var owner = project.path("owner");
            if (!owners.contains(id(owner)) || !text(owner, "login").equalsIgnoreCase(login)) throw incomplete();
            visible.add(project);
        }
        return new Projects(visible, projects.size() - visible.size());
    }

    public List<Plan> plans(Projects projects, Set<String> selected) {
        var result = new ArrayList<Plan>();
        for (var listed : projects.visible()) {
            // Only a public project supplies text. Its first membership page also carries the project details.
            var project = request.read(ITEMS, Map.of("id", id(listed), "details", true))
                    .path("node");
            verifyParent(listed, project);
            if (!project.path("owner").equals(listed.path("owner"))
                    || !project.path("items").has("nodes")) throw incomplete();
            var items = new ArrayList<Entry>();
            for (var item : children(project, ITEMS, "items")) {
                String type = text(item, "type");
                if (!type.equals("ISSUE") && !type.equals("PULL_REQUEST")) continue;
                if (!selected.contains(id(item.path("content")))) continue;
                items.add(new Entry(item, children(item, VALUES, "fieldValues")));
            }
            result.add(new Plan(
                    project, children(project, FIELDS, "fields"), items, children(project, UPDATES, "statusUpdates")));
        }
        return result;
    }

    /** A lost grant withdraws an earlier copy. A changed version only rejects the incomplete read. */
    public static final class ProjectUnavailable extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        private final String project;

        ProjectUnavailable(String project) {
            super("The GitHub Project is no longer available");
            this.project = project;
        }

        public String project() {
            return project;
        }
    }

    private static void verifyParent(JsonNode parent, JsonNode current) {
        if (parent.has("public") && current.isNull()) throw new ProjectUnavailable(id(parent));
        if (!id(current).equals(id(parent))) throw incomplete();
        if (parent.has("public") && !flag(current, "public")) throw new ProjectUnavailable(id(parent));
        if (!time(current, "updatedAt").equals(time(parent, "updatedAt"))) throw incomplete();
    }

    private List<JsonNode> children(JsonNode parent, String document, String field) {
        return pages(
                document,
                Map.of("id", id(parent)),
                "node",
                field,
                root -> {
                    verifyParent(parent, root);
                    return true;
                },
                parent);
    }

    private List<JsonNode> pages(
            String document, Map<String, Object> arguments, String root, String field, Predicate<JsonNode> enabled) {
        return pages(document, arguments, root, field, enabled, null);
    }

    private List<JsonNode> pages(
            String document,
            Map<String, Object> arguments,
            String root,
            String field,
            Predicate<JsonNode> enabled,
            @Nullable JsonNode parent) {
        Map<String, Object> variables = new HashMap<>(arguments);
        var cursors = new HashSet<String>();
        var seen = new HashSet<String>();
        var result = new ArrayList<JsonNode>();
        int expected = -1;
        while (true) {
            var owner = expected < 0 && parent != null && parent.path(field).has("nodes")
                    ? parent
                    : request.read(document, variables).path(root);
            if (!enabled.test(owner)) {
                if (expected >= 0) throw incomplete();
                return List.of();
            }
            var connection = owner.path(field);
            var info = connection.path("pageInfo");
            var nodes = connection.path("nodes");
            int count = connection.path("totalCount").asInt(-1);
            if (count < 0 || (expected >= 0 && expected != count) || !nodes.isArray()) throw incomplete();
            expected = count;
            for (var node : nodes) {
                if (!node.isObject()) throw incomplete();
                if (!field.equals("fieldValues") || node.has("id")) {
                    if (!seen.add(id(node))) throw incomplete();
                } else {
                    text(node, "__typename");
                }
                result.add(node);
            }
            if (!flag(info, "hasNextPage")) {
                if (result.size() != expected) throw incomplete();
                return result;
            }
            String cursor = text(info, "endCursor");
            if (nodes.isEmpty() || result.size() >= expected || !cursors.add(cursor)) throw incomplete();
            variables.put("after", cursor);
        }
    }

    static IllegalStateException incomplete() {
        return new IllegalStateException("GitHub returned incomplete planning data");
    }

    public static String id(JsonNode node) {
        return text(node, "id");
    }

    static boolean flag(JsonNode node, String field) {
        if (!node.path(field).isBoolean()) throw incomplete();
        return node.path(field).asBoolean();
    }

    static String text(JsonNode node, String field) {
        String value = node.path(field).asString("");
        if (!node.path(field).isString() || value.isBlank()) throw incomplete();
        return value;
    }

    static @Nullable String optional(JsonNode node, String field) {
        var value = node.path(field);
        if (value.isNull()) return null;
        if (!value.isString()) throw incomplete();
        return value.asString();
    }

    static Instant time(JsonNode node, String field) {
        return Instant.parse(text(node, field));
    }
}
