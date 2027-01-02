package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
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

    /** Deletes the saved work and its note. */
    void delete(PersonAct act, long ws, UUID id);
}
