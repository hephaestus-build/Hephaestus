package de.tum.cit.aet.hephaestus.context.commands.scm.feedback;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.commands.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.web.ApplicationProperties;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.mockito.Answers;

public final class ScmFeedbackFixtures {
    private static final String SERVER_URL = "https://github.com";
    private static final AtomicLong NEXT = new AtomicLong(100);
    static final WorkspaceAddress ADDRESSES = slug -> "https://hephaestus.example/w/" + slug;

    private ScmFeedbackFixtures() {}

    public static CommentTarget target(WorkspaceConnectionRef integration, String subject, @Nullable String head) {
        return target(integration, subject, "a".repeat(40), head);
    }

    public static CommentTarget target(
            WorkspaceConnectionRef integration, String subject, String base, @Nullable String head) {
        long id = NEXT.incrementAndGet();
        boolean issue =
                subject.contains("/issues/") || (integration.kind().name().equals("GITLAB") && subject.contains("#"));
        CommentTarget.Item item =
                new CommentTarget.Item(integration.workspaceId(), id, issue ? "scm.issue" : "scm.pull_request");
        ItemVersion version = head == null
                ? new ItemVersion("test-unpinned", null)
                : ScmVersion.pullRequest(base, head, "Test", null);
        // The scripted GitLab gives a merge request its number as its global ID, unless a test says otherwise.
        long nativeId = Long.parseLong(subject.replaceFirst(".*\\D", ""));
        var place = new CommentTarget.Place(SERVER_URL, subject, nativeId, head == null ? null : base, head);
        return new CommentTarget(item, integration, new CommentTarget.Version(version.value(), version.baseVersion()))
                .at(place);
    }

    public static ScmCommentTargetResolver resolver() {
        return mock(ScmCommentTargetResolver.class, call -> {
            return switch (call.getMethod().getName()) {
                case "serverUrl" ->
                    call.<CommentTarget>getArgument(0).reachable().serverUrl();
                case "subject" -> call.<CommentTarget>getArgument(0).reachable().subject();
                case "nativeId" ->
                    call.<CommentTarget>getArgument(0).reachable().nativeId();
                default -> Answers.RETURNS_DEFAULTS.answer(call);
            };
        });
    }

    public static ScmCommentFormatter formatter() {
        return formatter("team");
    }

    public static ScmCommentFormatter formatter(String slug) {
        return new ScmCommentFormatter(
                new ApplicationProperties(null, new ApplicationProperties.Webapp("https://hephaestus.example")),
                workspaces(slug),
                ADDRESSES);
    }

    /** Writes a footer in the form that v1.0.0-rc.1 posted: today's words, without the disclosure marker above them. */
    public static ScmCommentFormatter formatterBeforeDisclosureMarker(String slug) {
        return new ScmCommentFormatter(
                new ApplicationProperties(null, new ApplicationProperties.Webapp("https://hephaestus.example")),
                workspaces(slug),
                ADDRESSES) {
            @Override
            public Footer footer(CommentTarget.Item item) {
                var footer = super.footer(item);
                String marker = ScmCommentFormatter.DISCLOSURE + "\n";
                return new Footer(
                        footer.workspaceId(),
                        footer.summary().replace(marker, ""),
                        footer.lineNote().replace(marker, ""));
            }
        };
    }

    private static Workspaces workspaces(String slug) {
        return mock(Workspaces.class, call -> {
            if (call.getMethod().getName().equals("find"))
                return Optional.of(
                        new WorkspaceFacts(call.getArgument(0), slug, "Team", false, WorkspaceFacts.State.ACTIVE));
            return Answers.RETURNS_DEFAULTS.answer(call);
        });
    }

    /**
     * A summary, a line note and a file note with fresh write identities, worded with the Markdown that posted text
     * escapes or keeps: a code span, a mention, an HTML tag and a list.
     */
    public static CommentBatch readbackPackage(String label, String path, int line) {
        String run = label + "-" + UUID.randomUUID();
        var summary = new SummaryComment(
                copyId(run + "-summary"),
                "Readback check " + label + ".\n\n- Keep `deactivateUser` <b>as is</b>, @alice.\n- A second point.",
                copyId(run + "-summary").toString(),
                marker(run + "-summary"));
        return new CommentBatch(
                summary,
                List.of(
                        workNote(
                                anchor(path, line),
                                "This line reads `SECRET_TOKEN` from <env>; " + label + ".",
                                run + "-line"),
                        workNote(
                                new CommentAnchor(path, null, null, null),
                                "This file has no test; " + label + ".",
                                run + "-file")));
    }

    private static String marker(String key) {
        return FeedbackTestMarkers.marker(key, "summary");
    }

    public static UUID copyId(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    public static SummaryComment summary(String body, @Nullable String marker) {
        return new SummaryComment(
                copyId(body + marker), body, copyId(body + marker).toString(), marker);
    }

    public static InlineComment line(CommentAnchor anchor, String body, String marker, String key) {
        return new InlineComment(copyId(key), anchor, body, key, marker);
    }

    public static InlineComment workNote(CommentAnchor anchor, String body, String label) {
        String part = anchor.endLine() == null ? "file-1" : "line-1";
        String key = FeedbackTestMarkers.key(label);
        return new InlineComment(
                copyId(label), anchor, body, key + ":" + part, FeedbackTestMarkers.marker(label, part));
    }

    public static CommentAnchor anchor(String path, int line) {
        return anchor(path, line, null);
    }

    public static CommentAnchor anchor(String path, int line, @Nullable Integer start) {
        return new CommentAnchor(path, start, line, CommentAnchor.Side.NEW);
    }

    public static CommentAnchor range(String path, int start, int end) {
        return new CommentAnchor(path, start, end, CommentAnchor.Side.NEW);
    }
}
