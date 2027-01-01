package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission.ProjectRead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabReadProgress;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.graphql.client.ClientGraphQlResponse;

/** The numbers that wait for a new read, independent of the cursor and lower time limit of the changed items. */
public final class GitLabRetryPage {
    private final GitLabReadProgress progress;
    private final SyncCursorKind kind;
    private final Set<Integer> resolved = new HashSet<>();
    private final Instant runStart;
    private boolean waiting;
    private boolean done;

    public GitLabRetryPage(GitLabReadProgress progress, SyncCursorKind kind, Instant runStart) {
        this.progress = progress;
        this.kind = kind;
        this.runStart = runStart;
    }

    /** The next page. Empty when this run asked for each number once, or after {@link #stop}. */
    public List<String> oldest(ProjectRead read, int pageSize) {
        if (done) return List.of();
        var numbers = progress.retryPage(read, kind, runStart, pageSize);
        if (numbers.isEmpty()) done = true;
        else waiting = true;
        return numbers.stream().map(Object::toString).toList();
    }

    /** GitLab did not answer for a page, so the rest waits for the next run. */
    public void stop() {
        done = true;
    }

    /** Only a whole answer for the same project can prove that a requested number is gone. */
    public boolean accept(
            ClientGraphQlResponse response,
            ProjectRead read,
            List<String> requested,
            GitLabGraphQlResponseHandler handler) {
        if (requested.isEmpty()) return handler.isProject(response, read.nativeId());
        String path = kind == SyncCursorKind.ISSUE ? "project.issues" : "project.mergeRequests";
        if (!handler.isWholePageOf(response, read.nativeId(), path)
                || !Boolean.FALSE.equals(
                        response.field(path + ".pageInfo.hasNextPage").getValue())) return false;
        List<?> nodes = response.field(path + ".nodes").getValue();
        if (nodes == null
                || !Integer.valueOf(nodes.size())
                        .equals(response.field(path + ".count").getValue())) return false;
        Set<String> missing = new HashSet<>(requested);
        for (Object node : nodes) {
            if (!(node instanceof Map<?, ?> item) || !missing.remove(String.valueOf(item.get("iid")))) return false;
        }
        missing.forEach(iid -> resolved.add(Integer.valueOf(iid)));
        return true;
    }

    public void failed(ProjectRead read, Map<String, Object> node) {
        int iid = number(node);
        progress.retryLater(read, kind, iid);
        resolved.remove(iid);
        waiting = true;
    }

    public void stored(Map<String, Object> node) {
        if (waiting) resolved.add(number(node));
    }

    public void finishPage(ProjectRead read) {
        if (!resolved.isEmpty()) {
            progress.resolved(read, kind, Set.copyOf(resolved));
            resolved.clear();
        }
    }

    private static int number(Map<String, Object> node) {
        int iid = Integer.parseInt(String.valueOf(node.get("iid")));
        if (iid <= 0) throw new GitLabSyncException("Missing GitLab item number");
        return iid;
    }
}
