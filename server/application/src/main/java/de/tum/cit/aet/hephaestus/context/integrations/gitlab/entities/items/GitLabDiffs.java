package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Position;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Diff;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Diffs;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Subject;
import java.io.Serial;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/** The current diff refs and old path that GitLab requires to place an inline note. */
final class GitLabDiffs {
    private GitLabDiffs() {}

    private static final int PAGE = 100;
    private static final int MAX_FILES = 1000;

    private static int count(Revision revision) {
        // GitLab caps changes_count at "1000+". A capped count cannot certify the last page.
        String count = revision.count();
        if (count == null || !count.matches("[0-9]{1,4}\\+?")) throw new Unread();
        return count.endsWith("+") ? MAX_FILES + 1 : Integer.parseInt(count);
    }

    private static List<Diff> files(ReadClient client, Subject subject, Revision before, int start, int total) {
        int expected = Math.max(0, Math.min(PAGE, total - start));
        var request = new Diffs(subject, start / PAGE + 1);
        // The count can arrive before GitLab has made the page available. Retry only on the same revision.
        for (int attempt = 0; attempt < 2; attempt++) {
            var files = client.send(GitLabWorkRequests.DIFFS, request);
            if (!before.equals(client.send(GitLabWorkRequests.REVISION, subject))) throw new Unread();
            if (files.size() != expected) continue;
            var paths = new HashSet<String>();
            for (var file : files)
                if (file.path() == null || file.path().isBlank() || !paths.add(file.path())) throw new Unread();
            return files;
        }
        throw new Unread();
    }

    private static final class Unread extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    static Optional<Position> position(
            ReadClient client, Subject subject, long nativeId, String revision, String place) {
        int split = place.lastIndexOf("#L");
        if (!subject.mergeRequest() || split <= 0 || !place.substring(split + 2).matches("[1-9][0-9]{0,8}"))
            return Optional.empty();
        var before = client.send(GitLabWorkRequests.REVISION, subject);
        var refs = before.refs();
        if (!before.matches(subject, nativeId)
                || before.locked()
                || !revision.equals(before.sha())
                || refs == null
                || !revision.equals(refs.head())
                || refs.base() == null
                || refs.start() == null) return Optional.empty();
        var path = place.substring(0, split);
        int line = Integer.parseInt(place.substring(split + 2));
        try {
            int total = count(before);
            for (int offset = 0; offset < Math.min(total, MAX_FILES); offset += PAGE) {
                for (var file : files(client, subject, before, offset, total)) {
                    if (!path.equals(file.path())) continue;
                    if (!complete(file)
                            || file.oldPath() == null
                            || file.oldPath().isBlank()) return Optional.empty();
                    return Optional.of(new Position(refs.base(), refs.start(), revision, file.oldPath(), path, line));
                }
            }
        } catch (Unread incomplete) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static boolean complete(Diff file) {
        return !file.collapsed()
                && !file.tooLarge()
                && file.diff() != null
                && !file.diff().isBlank();
    }
}
