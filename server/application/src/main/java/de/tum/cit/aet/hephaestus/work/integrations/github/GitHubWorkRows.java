package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.StoredWorkRows;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.StoredWorkRowsRepository;
import org.springframework.stereotype.Component;

/** The work of GitHub, until it has tables of its own. */
@Component
@ConditionalOnServerRole
class GitHubWorkRows extends StoredWorkRows {
    GitHubWorkRows(GitHubManifest manifest, StoredWorkRowsRepository rows) {
        super(manifest, rows);
    }
}
