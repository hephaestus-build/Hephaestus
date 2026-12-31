package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import org.jspecify.annotations.Nullable;

/** Stored rows of GitLab for tests without a database. */
public final class GitLabTestEntities {

    private GitLabTestEntities() {}

    /** A project whose id at GitLab is its row id. */
    public static Project project(long id, String path, @Nullable String defaultBranch) {
        var project = new Project();
        project.setId(id);
        project.setNativeId(id);
        project.setProviderId(1L);
        project.setPathWithNamespace(path);
        project.setName(path.substring(path.lastIndexOf('/') + 1));
        project.setDefaultBranch(defaultBranch);
        return project;
    }
}
