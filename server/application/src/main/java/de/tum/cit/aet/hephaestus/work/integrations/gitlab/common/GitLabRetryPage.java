package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission.ProjectRead;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.graphql.client.ClientGraphQlResponse;

/** One page of earlier failures, independent of the cursor and lower time limit of the changed items. */
public final class GitLabRetryPage {
    private final GitLabReadProgress progress;
    private final SyncCursorKind kind;
    private final Set<Integer> resolved = new HashSet<>();
    private boolean waiting;

    public GitLabRetryPage(GitLabReadProgress progress, SyncCursorKind kind) {
        this.progress = progress;
        this.kind = kind;
    }

    public List<String> oldest(ProjectRead read, int pageSize) {
        var numbers = progress.retryPage(read, kind, pageSize);
        waiting = !numbers.isEmpty();
        return numbers.stream().map(Object::toString).toList();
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
