package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils;
import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

public final class RepositoryProviderNotConnectedException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    public RepositoryProviderNotConnectedException(String workspaceSlug) {
        super(HttpStatus.CONFLICT, problem(workspaceSlug), null);
    }

    private static ProblemDetail problem(String workspaceSlug) {
        var problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                LoggingUtils.sanitizeForLog("This repository connection is unavailable in “" + workspaceSlug
                        + "”. Choose an active connection."));
        problem.setTitle("Repository connection unavailable");
        return problem;
    }
}
