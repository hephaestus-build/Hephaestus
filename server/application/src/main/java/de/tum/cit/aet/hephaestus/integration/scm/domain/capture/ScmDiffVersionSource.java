package de.tum.cit.aet.hephaestus.integration.scm.domain.capture;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;

/** For a provider that versions a diff separately from its two commits. */
public interface ScmDiffVersionSource {
    IntegrationKind kind();

    Version capture(long workspaceId, String projectPath, int number, String base, String head);

    record Version(long id, String base, String start, String head) {}
}
