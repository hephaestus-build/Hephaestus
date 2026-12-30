package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The work that an admin saved for tests. A case that is not the caller's own is not found. */
@NamedInterface(name = "review", propagate = false)
public interface SavedCases {
    /** Reads the work once and stores it. It requests no job and no model call. */
    SavedCaseDTO save(PersonAct act, ReviewRequest request, @Nullable String note);

    CursorPageDTO<SavedCaseDTO> list(PersonAct act, long ws, @Nullable String cursor, int size);

    /** Replaces the owner's note. A blank text removes it. */
    SavedCaseDTO editNote(PersonAct act, long ws, UUID id, String note);

    /** A null outcome clears the expected answer. */
    SavedCaseDTO editExpected(PersonAct act, long ws, UUID id, @Nullable ResultOutcome outcome);

    /** Deletes the saved work, its note and its expected answer. */
    void delete(PersonAct act, long ws, UUID id);
}
