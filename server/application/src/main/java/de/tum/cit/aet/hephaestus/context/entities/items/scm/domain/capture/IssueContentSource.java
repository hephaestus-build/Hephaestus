package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;

public final class IssueContentSource {
    private IssueContentSource() {}

    public static final SourceKind CORE = new SourceKind("scm.issue.core");
    public static final SourceKind COMMENTS = new SourceKind("scm.issue.comments");
}
