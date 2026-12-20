package de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerPages.body;
import static de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerPages.field;
import static de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerPages.graphField;
import static de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerPages.pages;
import static de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerPages.request;
import static de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerPages.string;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ActiveScmConnections.ActiveScm;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebClients;
import de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerReader;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabWorkMarkerReader implements WorkMarkerReader {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final GitLabGraphQlClientProvider gitlab;
    private final GitLabWebClients webClients;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public void read(ActiveScm credential, Target target, Consumer<NativePart> consume) {
        var client = gitlab.forRestoreRead(credential);
        long projectId = target.repositoryId();
        int number = target.number();
        String document = """
            query WorkDeliveryMarkerPage($project: ID!, $iid: String!, $before: String) {
                currentUser { id }
                project(fullPath: $project) {
                    id
                    target: %s(iid: $iid) {
                        notes(last: 100, before: $before) {
                            pageInfo { hasPreviousPage startCursor }
                            nodes { id body discussion { id } author { id } position { oldLine newLine } }
                        }
                    }
                }
            }
            """.formatted(target.mergeRequest() ? "mergeRequest" : "issue");
        var variables =
                Map.<String, @Nullable Object>of("project", target.repositoryPath(), "iid", Integer.toString(number));
        // The noteable's flat notes connection includes the notes of its discussions and paginates across them.
        pages(
                before -> {
                    var response = request(client, document, variables, "before", before);
                    var project = graphField(response, "project");
                    if (!("gid://gitlab/Project/" + projectId).equals(project.get("id")))
                        throw new ReadFailure("no-binding");
                    String viewer = userId(response.field("currentUser").getValue());
                    var notes = field(field(project, "target"), "notes");
                    if (!(notes.get("nodes") instanceof List<?> nodes)) throw new ReadFailure("incomplete-page");
                    for (var value : nodes) {
                        if (!(value instanceof Map<?, ?> node)) throw new ReadFailure("incomplete-page");
                        String author = userId(node.get("author"));
                        Boolean own = (viewer == null || author == null) ? null : viewer.equals(author);
                        String threadRef = node.get("discussion") instanceof Map<?, ?> discussion
                                        && discussion.get("id") instanceof String id
                                ? id
                                : null;
                        consume.accept(NativePart.fromProvider(
                                string(node, "id"), threadRef, body(node), own, false, onLine(node)));
                    }
                    if (viewer == null) throw new ReadFailure("incomplete-page");
                    return notes;
                },
                "hasPreviousPage",
                "startCursor",
                note -> {});
        if (target.mergeRequest()) readDrafts(credential, projectId, number, consume);
    }

    private static boolean onLine(Map<?, ?> note) {
        if (note.containsKey("position") && note.get("position") == null) return false;
        var position = field(note, "position");
        if (!position.containsKey("oldLine") || !position.containsKey("newLine"))
            throw new ReadFailure("incomplete-page");
        return position.get("oldLine") instanceof Number || position.get("newLine") instanceof Number;
    }

    private static @Nullable String userId(@Nullable Object user) {
        return user instanceof Map<?, ?> fields && fields.get("id") instanceof String id && !id.isBlank() ? id : null;
    }

    private void readDrafts(ActiveScm credential, long projectId, int number, Consumer<NativePart> consume) {
        if (!(credential.config() instanceof ConnectionConfig.GitLabConfig config) || credential.bearer() == null)
            throw new ReadFailure("no-binding");
        var uri = UriComponentsBuilder.fromUriString(config.serverUrl())
                .pathSegment(
                        "api",
                        "v4",
                        "projects",
                        Long.toString(projectId),
                        "merge_requests",
                        Integer.toString(number),
                        "draft_notes")
                .build()
                .toUri();
        var rows = webClients
                .builder()
                .build()
                .get()
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(
                        Objects.requireNonNull(credential.bearer()).token()))
                .retrieve()
                .bodyToMono(JsonNode.class)
                .block(REQUEST_TIMEOUT);
        if (rows == null || !rows.isArray()) throw new ReadFailure("incomplete-page");
        for (var draft : rows) {
            if (!draft.path("id").isIntegralNumber() || !draft.path("note").isString())
                throw new ReadFailure("incomplete-page");
            String id = "gitlab-draft:" + projectId + ":" + number + ":"
                    + draft.path("id").asLong();
            consume.accept(new NativePart(id, null, draft.path("note").asString(), true, true, false));
        }
    }
}
