package de.tum.cit.aet.hephaestus.delivery.scm.feedback;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.LineNote;
import de.tum.cit.aet.hephaestus.delivery.spi.OnWorkPackage;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryContent;
import de.tum.cit.aet.hephaestus.platform.web.ApplicationProperties;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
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

    private ScmFeedbackFixtures() {}

    public static FeedbackTarget target(WorkspaceConnectionRef integration, String subject, @Nullable String head) {
        return target(integration, subject, "a".repeat(40), head);
    }

    public static FeedbackTarget target(
            WorkspaceConnectionRef integration, String subject, String base, @Nullable String head) {
        long id = NEXT.incrementAndGet();
        boolean issue =
                subject.contains("/issues/") || (integration.kind().name().equals("GITLAB") && subject.contains("#"));
        ItemRef item = new ItemRef(
                integration.workspaceId(), id, new ItemKind(issue ? "scm.issue" : "scm.pull_request"), id, null, null);
        ItemVersion version = head == null
                ? new ItemVersion("test-unpinned", null)
                : ScmVersion.pullRequest(base, head, "Test", null);
        // The scripted GitLab gives a merge request its number as its global ID, unless a test says otherwise.
        long nativeId = Long.parseLong(subject.replaceFirst(".*\\D", ""));
        var place = new FeedbackTarget.Place(SERVER_URL, subject, nativeId, head == null ? null : base, head);
        return new FeedbackTarget(item, integration, version).at(place);
    }

    public static ScmFeedbackTargetResolver resolver() {
        return mock(ScmFeedbackTargetResolver.class, call -> {
            return switch (call.getMethod().getName()) {
                case "serverUrl" ->
                    call.<FeedbackTarget>getArgument(0).reachable().serverUrl();
                case "subject" ->
                    call.<FeedbackTarget>getArgument(0).reachable().subject();
                case "nativeId" ->
                    call.<FeedbackTarget>getArgument(0).reachable().nativeId();
                default -> Answers.RETURNS_DEFAULTS.answer(call);
            };
        });
    }

    public static ScmFeedbackFormatter formatter() {
        return formatter("team");
    }

    public static ScmFeedbackFormatter formatter(String slug) {
        return new ScmFeedbackFormatter(
                new ApplicationProperties(null, new ApplicationProperties.Webapp("https://hephaestus.example")),
                workspaces(slug));
    }

    /** Writes a footer in the form that v1.0.0-rc.1 posted: today's words, without the disclosure marker above them. */
    public static ScmFeedbackFormatter formatterBeforeDisclosureMarker(String slug) {
        return new ScmFeedbackFormatter(
                new ApplicationProperties(null, new ApplicationProperties.Webapp("https://hephaestus.example")),
                workspaces(slug)) {
            @Override
            public Footer footer(ItemRef item) {
                var footer = super.footer(item);
                String marker = ScmFeedbackFormatter.DISCLOSURE + "\n";
                return new Footer(
                        footer.workspaceId(),
                        footer.summary().replace(marker, ""),
                        footer.lineNote().replace(marker, ""));
            }
        };
    }

    private static WorkspaceSummaryQuery workspaces(String slug) {
        return mock(WorkspaceSummaryQuery.class, call -> {
            if (call.getMethod().getName().equals("findById"))
                return Optional.of(new WorkspaceSummaryQuery.WorkspaceSummary(call.getArgument(0), slug, "Team"));
            return Answers.RETURNS_DEFAULTS.answer(call);
        });
    }

    /**
     * A summary, a line note and a file note with fresh write identities, worded with the Markdown that posted text
     * escapes or keeps: a code span, a mention, an HTML tag and a list.
     */
    public static OnWorkPackage readbackPackage(String label, String path, int line) {
        String run = label + "-" + UUID.randomUUID();
        var summary = new SummaryContent(
                copyId(run + "-summary"),
                "Readback check " + label + ".\n\n- Keep `deactivateUser` <b>as is</b>, @alice.\n- A second point.",
                copyId(run + "-summary").toString(),
                marker(run + "-summary"));
        return new OnWorkPackage(
                summary,
                List.of(
                        workNote(
                                anchor(path, line),
                                "This line reads `SECRET_TOKEN` from <env>; " + label + ".",
                                run + "-line"),
                        workNote(
                                new FeedbackAnchor(path, null, null, null),
                                "This file has no test; " + label + ".",
                                run + "-file")));
    }

    private static String marker(String key) {
        return FeedbackTestMarkers.marker(key, "summary");
    }

    public static UUID copyId(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    public static SummaryContent summary(String body, @Nullable String marker) {
        return new SummaryContent(
                copyId(body + marker), body, copyId(body + marker).toString(), marker);
    }

    public static LineNote line(FeedbackAnchor anchor, String body, String marker, String key) {
        return new LineNote(copyId(key), anchor, body, key, marker);
    }

    public static LineNote workNote(FeedbackAnchor anchor, String body, String label) {
        String part = anchor.endLine() == null ? "file-1" : "line-1";
        String key = FeedbackTestMarkers.key(label);
        return new LineNote(copyId(label), anchor, body, key + ":" + part, FeedbackTestMarkers.marker(label, part));
    }

    public static FeedbackAnchor anchor(String path, int line) {
        return anchor(path, line, null);
    }

    public static FeedbackAnchor anchor(String path, int line, @Nullable Integer start) {
        return new FeedbackAnchor(path, start, line, CitationSide.NEW);
    }

    public static FeedbackAnchor range(String path, int start, int end) {
        return new FeedbackAnchor(path, start, end, CitationSide.NEW);
    }
}
