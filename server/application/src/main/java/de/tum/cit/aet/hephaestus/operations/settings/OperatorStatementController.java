package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.instance.OperatorStatementDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.OperatorStatementQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Every signed-in person may read who runs the server, also before they join a workspace (ADR 0125 decision 10). */
@RestController
@ConditionalOnServerRole
@RequestMapping("/operator")
@Tag(name = "Operator", description = "Who runs this server")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class OperatorStatementController {
    private final OperatorStatementQuery statements;

    @GetMapping
    @Operation(operationId = "getOperatorStatement", summary = "Get who runs this server and its support resources")
    public OperatorStatementDTO get() {
        return statements.operatorStatement();
    }
}
