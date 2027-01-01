package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeFileSizeDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.io.Serial;
import java.util.List;

/** The practice has more bytes as files than a save permits. The message names the largest files, never their text. */
public final class PracticeTooLargeException extends InvalidInputException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final long sizeBytes;
    private final transient List<PracticeFileSizeDTO> largestFiles;

    PracticeTooLargeException(String message, long sizeBytes, List<PracticeFileSizeDTO> largestFiles) {
        super(message);
        this.sizeBytes = sizeBytes;
        this.largestFiles = List.copyOf(largestFiles);
    }

    public long sizeBytes() {
        return sizeBytes;
    }

    public List<PracticeFileSizeDTO> largestFiles() {
        return largestFiles;
    }
}
