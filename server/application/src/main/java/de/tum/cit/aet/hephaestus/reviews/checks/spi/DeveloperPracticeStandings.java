package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import java.util.List;

/** The developer's own practice profile, with the authority checks needed for conversational use. */
@RawCheckAccess
public interface DeveloperPracticeStandings {
    List<AssessmentPort.Standing> standings(long workspaceId, long accountId);
}
