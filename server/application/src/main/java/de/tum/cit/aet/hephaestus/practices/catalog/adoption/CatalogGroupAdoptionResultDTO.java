package de.tum.cit.aet.hephaestus.practices.catalog.adoption;

import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDTO;
import java.util.List;
import org.jspecify.annotations.NonNull;

public record CatalogGroupAdoptionResultDTO(
        @NonNull List<PracticeDTO> added, @NonNull List<PracticeDTO> moved) {}
