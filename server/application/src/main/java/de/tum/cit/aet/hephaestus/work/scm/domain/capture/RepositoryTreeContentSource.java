package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;

public final class RepositoryTreeContentSource {
    private RepositoryTreeContentSource() {}

    public static final SourceKind KIND = new SourceKind("scm.repository.tree");
}
