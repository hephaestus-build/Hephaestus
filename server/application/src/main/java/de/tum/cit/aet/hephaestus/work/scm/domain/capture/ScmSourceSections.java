package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceSections;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class ScmSourceSections implements SourceSections {
    @Override
    public Map<SourceKind, String> sections() {
        return Map.ofEntries(
                Map.entry(PullRequestContentSource.DIFF, "change"),
                Map.entry(PullRequestContentSource.COMMENTS, "discussion"),
                Map.entry(IssueContentSource.COMMENTS, "discussion"),
                Map.entry(GeneralReviewCommentContentSource.KIND, "discussion"),
                Map.entry(ReviewThreadContentSource.KIND, "decisions"),
                Map.entry(LinkedWorkItemContentSource.KIND, "issues"),
                Map.entry(RepositoryTreeContentSource.KIND, "repository"),
                Map.entry(PullRequestChecksRecord.KIND, "tests"));
    }

    @Override
    public Map<SourceKind, String> rest() {
        return Map.of(PullRequestContentSource.CORE, "commits");
    }
}
