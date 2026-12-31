package de.tum.cit.aet.hephaestus.work.integrations.outline.collection;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The collections that an Outline connection includes")
public record ConnectionCollectionListDTO(@NonNull List<ConnectionCollectionDTO> collections) {}
