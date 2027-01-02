package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.dto.ReviewProblemDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.dto.ReviewCheckDetailDTO;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One check or problem for an admin: its quotes only from work that this admin may open in its tool now. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class ReviewCheckDetails {
    private final ReviewCheckQueryService checks;
    private final CheckReaders readers;

    public ReviewCheckDetailDTO check(long workspaceId, UUID checkId, long readerAccountId) {
        return readers.withQuotes(workspaceId, readerAccountId, access -> checks.get(workspaceId, checkId, access));
    }

    public ReviewProblemDetailDTO problem(long workspaceId, UUID problemId, long readerAccountId) {
        return readers.withQuotes(
                workspaceId, readerAccountId, access -> checks.problem(workspaceId, problemId, access));
    }
}
