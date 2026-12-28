package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeConflictDTO;
import java.io.Serial;
import java.util.List;
import java.util.Objects;

/** Somebody changed some of the practices that a change names. Nothing of the change was written. */
public final class StalePracticesException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final transient List<PracticeConflictDTO> conflicts;

    public StalePracticesException(List<PracticeConflictDTO> conflicts) {
        super("Somebody changed these practices. Read them again before you change them.");
        this.conflicts = List.copyOf(conflicts);
    }

    public List<PracticeConflictDTO> conflicts() {
        return conflicts;
    }

    @Override
    public String getMessage() {
        return Objects.requireNonNull(super.getMessage());
    }
}
