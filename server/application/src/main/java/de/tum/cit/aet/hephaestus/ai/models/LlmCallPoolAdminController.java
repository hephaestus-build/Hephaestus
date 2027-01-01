package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The instance admin's view of the pools of provider capacity: which models share one, and the ceiling and rates that
 * every workspace's calls to them share.
 */
@RestController
@RequestMapping("/admin/llm/call-pools")
@Tag(name = "Admin LLM", description = "Instance-admin LLM connection and settings management")
@RequireInstanceAdmin
@ConditionalOnServerRole
@RequiredArgsConstructor
@Validated
public class LlmCallPoolAdminController {

    private final LlmCallPoolService pools;

    @GetMapping
    @Operation(summary = "List the pools of provider capacity", operationId = "adminListLlmCallPools")
    public ResponseEntity<List<LlmCallPoolDTO>> list() {
        return ResponseEntity.ok(pools.list().stream().map(LlmCallPoolDTO::from).toList());
    }

    @GetMapping("/models")
    @Operation(summary = "List every model with the pool it is in", operationId = "adminListLlmCallPoolModels")
    public ResponseEntity<List<LlmCallPoolModelDTO>> models() {
        return ResponseEntity.ok(pools.models());
    }
}
