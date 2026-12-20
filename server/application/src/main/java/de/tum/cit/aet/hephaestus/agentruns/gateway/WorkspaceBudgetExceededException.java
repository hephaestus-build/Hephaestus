package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.NamedInterface;
import org.springframework.web.server.ResponseStatusException;

/** A complete workspace is refused, never silently trimmed to fit its advertised budget. */
@NamedInterface(name = "gateway", propagate = false)
public final class WorkspaceBudgetExceededException extends ResponseStatusException {
    @Serial
    private static final long serialVersionUID = 1L;

    public WorkspaceBudgetExceededException(long bytes, long budget) {
        super(HttpStatus.CONTENT_TOO_LARGE, "WORKSPACE_BUDGET_EXCEEDED");
        getBody().setType(ProblemType.WORKSPACE_BUDGET_EXCEEDED.uri());
        getBody().setProperty("workspaceBytes", bytes);
        getBody().setProperty("workspaceByteBudget", budget);
    }
}
