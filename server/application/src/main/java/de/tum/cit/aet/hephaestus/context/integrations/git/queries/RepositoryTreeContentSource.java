package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;

public final class RepositoryTreeContentSource {
    private RepositoryTreeContentSource() {}

    public static final SourceKind KIND = new SourceKind("scm.repository.tree");
}
