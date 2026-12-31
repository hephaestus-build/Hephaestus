package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultReaders;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewProblemDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDetailDTO;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One result or problem for an admin: its quotes only from work that this admin may open in its tool now. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class ReviewResultDetails {
    private final ReviewResultQueryService results;
    private final ResultReaders readers;

    public ReviewResultDetailDTO result(long workspaceId, UUID resultId, long readerAccountId) {
        return readers.withQuotes(workspaceId, readerAccountId, access -> results.get(workspaceId, resultId, access));
    }

    public ReviewProblemDetailDTO problem(long workspaceId, UUID problemId, long readerAccountId) {
        return readers.withQuotes(
                workspaceId, readerAccountId, access -> results.problem(workspaceId, problemId, access));
    }
}
