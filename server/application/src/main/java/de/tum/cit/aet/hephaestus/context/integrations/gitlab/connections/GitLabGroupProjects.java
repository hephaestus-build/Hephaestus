package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections;

import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** The projects that GitLab lists for a group and its subgroups. */
public interface GitLabGroupProjects {
    record GroupProject(long id, String fullPath) {}

    /**
     * One page of the projects that the connection can read. Projects that are only shared into the group are left out.
     *
     * @throws org.springframework.web.ErrorResponseException for a cursor that names no page, and if GitLab refuses the
     *     request or does not answer
     */
    CursorPageDTO<GroupProject> listGroupProjects(
            GitLabCalls.Access connection, String groupFullPath, @Nullable String cursor, @Nullable String search);

    /** Whether the path lies below the group, at any depth. */
    static boolean isInside(String group, String path) {
        return path.toLowerCase(Locale.ROOT).startsWith(group.toLowerCase(Locale.ROOT) + "/");
    }
}
