package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerPages.body;
import static de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerPages.field;
import static de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerPages.graphField;
import static de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerPages.pages;
import static de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerPages.request;
import static de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerPages.string;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.spi.WorkMarkerReader;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabWorkMarkerReader implements WorkMarkerReader {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final GitLabGraphQlClientProvider gitlab;
    private final GitLabCalls calls;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public void read(SourceAccess credential, Target target, Consumer<NativePart> consume) {
        var bearer = credential.bearer();
        if (credential.source().kind() != kind() || bearer == null) throw new ReadFailure("no-binding");
        var access = calls.ofToken(credential.source().serverUrl(), bearer.token());
        var client = gitlab.forReads(access, REQUEST_TIMEOUT);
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
        if (target.mergeRequest()) readDrafts(access, projectId, number, consume);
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

    private static void readDrafts(
            GitLabCalls.Access access, long projectId, int number, Consumer<NativePart> consume) {
        var rows = access.read(
                        REQUEST_TIMEOUT,
                        JsonNode.class,
                        "/projects/{project}/merge_requests/{iid}/draft_notes",
                        projectId,
                        number)
                .getBody();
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
