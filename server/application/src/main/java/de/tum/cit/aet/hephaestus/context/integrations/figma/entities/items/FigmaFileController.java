package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.context.queries.WorkItemPageDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@ConditionalOnServerRole
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/work/figma/files")
@RequiredArgsConstructor
@Validated
@ApiResponse(
        responseCode = "400",
        description = "The requested page or file part is invalid",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
@ApiResponse(
        responseCode = "403",
        description = "Access to the connection changed",
        content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
public class FigmaFileController {
    private final WorkItems items;
    private final WorkReads reads;
    private final Clock clock;

    /**
     * @param fields what Figma says about the part besides its words, such as the type of a node
     * @param parent the key of the part that this part is inside
     */
    @Schema(name = "FigmaPart")
    public record FigmaPartDTO(
            @NonNull String partType,
            @NonNull String partKey,
            ItemContent.@NonNull Format format,
            @NonNull String content,
            @NonNull Map<String, String> fields,
            @Nullable String parent) {
        static FigmaPartDTO from(ItemContent.Part part) {
            var by = part.by();
            String body = part.content();
            if (by != null) {
                String name = by.name();
                body = (name == null ? "" : name + " · ") + (by.time() == null ? "" : by.time() + " ") + body;
            }
            var parent = part.parent();
            return new FigmaPartDTO(
                    part.partType().wire(),
                    part.partKey(),
                    part.format(),
                    body,
                    part.fields(),
                    parent == null ? null : parent.partKey());
        }
    }

    @Schema(name = "FigmaImage")
    public record FigmaImageDTO(
            @NonNull String mimeType,
            @NonNull String data,
            @NonNull String sha256) {
        static FigmaImageDTO from(WorkReads.Image image) {
            return new FigmaImageDTO(
                    image.mimeType(), Base64.getEncoder().encodeToString(image.data()), image.sha256());
        }
    }

    /** One saved version of the file. {@code name} is the name that a person gave it, {@code savedBy} who saved it. */
    @Schema(name = "FigmaVersion")
    public record FigmaVersionDTO(
            @NonNull String id,
            @Nullable Instant time,
            @Nullable String savedBy,
            @Nullable String name) {
        static FigmaVersionDTO from(ItemContent.Version version) {
            return new FigmaVersionDTO(version.id(), version.time(), version.authorName(), version.name());
        }
    }

    /**
     * @param versions the saved versions from the newest. Absent when the request did not ask for them
     */
    @Schema(name = "FigmaFilePage")
    public record FigmaFilePageDTO(
            @NonNull WorkItemPageDTO work,
            @NonNull List<FigmaPartDTO> parts,
            @Nullable List<FigmaVersionDTO> versions,
            @Nullable Gap gap,
            @Nullable FigmaImageDTO image) {}

    @GetMapping
    @RateLimited(RateLimit.PROVIDER_CALL)
    @ApiResponse(responseCode = "200", description = "The files available to this member", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "503", description = "The list is temporarily unavailable", content = @Content)
    @Operation(operationId = "listFigmaFiles", summary = "Find Figma files and FigJam boards by name")
    public ResponseEntity<CursorPageDTO<AdmittedWorkItemDTO>> list(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "") @Size(max = 1024) String name,
            @RequestParam(required = false) @Pattern(regexp = "0|[1-9][0-9]{0,9}") @Max(2147483547) @Nullable
                    String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        int offset = cursor == null ? 0 : Integer.parseInt(cursor);
        long account = CurrentAccount.requireId();
        var matches = reads.find(
                workspace.id(), "figma", account, Purpose.VIEW, new Find(FigmaSync.KIND, name, new Page(offset, size)));
        if (matches.gap().filter(gap -> gap != Gap.INCOMPLETE).isPresent()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .cacheControl(CacheControl.noStore())
                    .build();
        }
        var result = new ArrayList<AdmittedWorkItemDTO>();
        for (var match : matches.items()) {
            var reader = reads.bind(workspace.id(), match.connectionId(), account, Purpose.VIEW);
            FigmaReferences.file(reader, match.address().item(), match.address())
                    .ifPresent(result::add);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new CursorPageDTO<>(
                        result,
                        matches.next()
                                .map(page -> Integer.toString(page.offset()))
                                .orElse(null)));
    }

    @GetMapping("/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @ApiResponse(responseCode = "200", description = "The selected part of the design", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "404",
            description = "The file or part is unavailable to this member",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @Operation(
            operationId = "getFigmaFile",
            summary = "Open the nodes, one node, the comments or the saved versions of a Figma file")
    public ResponseEntity<FigmaFilePageDTO> open(
            WorkspaceContext workspace,
            @PathVariable @Pattern(regexp = "[1-9][0-9]{0,18}") String itemId,
            @RequestParam(defaultValue = "node") @Pattern(regexp = "node|comment") String partType,
            @RequestParam(required = false) @Pattern(regexp = "[0-9]{1,30}(:[0-9]{1,20})?") @Nullable String partKey,
            @RequestParam(required = false) @Pattern(regexp = "[A-Za-z0-9_-]{1,128}") @Nullable String version,
            @RequestParam(defaultValue = "false") boolean versions) {
        var type = PartType.of(partType);
        if (partKey != null && partKey.contains(":") != type.equals(PartType.NODE))
            throw new InvalidInputException("Choose a node or a comment.");
        if (versions && (partKey != null || version != null))
            throw new InvalidInputException("Ask for the saved versions of the whole file.");
        long numericId;
        try {
            numericId = Long.parseLong(itemId);
        } catch (NumberFormatException _) {
            throw new EntityNotFoundException("Figma file", itemId);
        }
        var whole = Address.item(FigmaSync.KIND, itemId);
        var part = partKey == null ? whole.parts(type) : whole.part(type, partKey);
        // The saved versions are asked for apart from the parts of the file.
        var address = versions ? whole : version == null ? part : part.at(version);
        for (var item : items.items(workspace.id(), Set.of(numericId))) {
            var connection = item.connectionId();
            if (connection == null || item.removedAt() != null || !item.kind().equals(FigmaSync.KIND)) continue;
            var reader = reads.bind(workspace.id(), connection, CurrentAccount.requireId(), Purpose.VIEW);
            var projection = reader.visibility(address);
            if (projection.isEmpty()) continue;
            var file = FigmaReferences.file(reader, itemId, address);
            if (file.isEmpty()) continue;
            var answer = versions ? reader.versions(address) : reader.open(address);
            if (answer == Gap.REFUSED || !projection.equals(reader.visibility(address))) continue;
            var content = answer instanceof ItemParts.Content found ? found : null;
            var work = new WorkItemPageDTO(
                    file.orElseThrow(),
                    content == null ? null : content.value().version(),
                    clock.instant(),
                    List.of(),
                    null,
                    null,
                    null);
            List<FigmaPartDTO> parts = content == null
                    ? List.of()
                    : content.value().parts().stream().map(FigmaPartDTO::from).toList();
            @Nullable
            List<FigmaVersionDTO> saved = content == null
                    ? null
                    : content.value()
                            .versions()
                            .map(all -> all.stream().map(FigmaVersionDTO::from).toList())
                            .orElse(null);
            Gap gap = content == null ? (Gap) answer : content.gap().orElse(null);
            FigmaImageDTO image = null;
            if (content != null && !versions && type.equals(PartType.NODE) && partKey != null) {
                var picture = address.at(content.value().version());
                var read = new WorkReads.Read(reader, UUID.randomUUID(), WorkReads.Owner.WORK);
                try {
                    switch (reads.picture(read, picture)) {
                        case WorkReads.Opened opened ->
                            image = opened.image().map(FigmaImageDTO::from).orElse(null);
                        case WorkReads.Unread unread -> gap = unread.reason();
                    }
                } finally {
                    reads.release(workspace.id(), read.owner(), read.cause());
                }
                if (!projection.equals(reader.visibility(address))) continue;
            }
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new FigmaFilePageDTO(work, parts, saved, gap, image));
        }
        throw new EntityNotFoundException("Figma file", itemId);
    }
}
