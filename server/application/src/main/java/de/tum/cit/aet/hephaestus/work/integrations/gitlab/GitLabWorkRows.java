package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.StoredWorkRows;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.StoredWorkRowsRepository;
import org.springframework.stereotype.Component;

/** The work of GitLab, until it has tables of its own. */
@Component
@ConditionalOnServerRole
class GitLabWorkRows extends StoredWorkRows {
    GitLabWorkRows(GitLabManifest manifest, StoredWorkRowsRepository rows) {
        super(manifest, rows);
    }
}
