package de.tum.cit.aet.hephaestus.reviews.requests.job;

import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.NamedInterface;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
@NamedInterface(name = "jobs", propagate = false)
public class ReviewJobStateConflictException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ReviewJobStateConflictException(String message) {
        super(message);
    }

    public ReviewJobStateConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
