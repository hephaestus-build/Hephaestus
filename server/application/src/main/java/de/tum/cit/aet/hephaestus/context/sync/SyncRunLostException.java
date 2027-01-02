package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailure;
import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/** Another server can continue the job, so this one stores nothing more. */
@NamedInterface(name = "sync", propagate = false)
public class SyncRunLostException extends RuntimeException implements TransientFailure {

    @Serial
    private static final long serialVersionUID = 1L;

    SyncRunLostException(long jobId) {
        super("This server does not hold sync job " + jobId + " any more");
    }
}
