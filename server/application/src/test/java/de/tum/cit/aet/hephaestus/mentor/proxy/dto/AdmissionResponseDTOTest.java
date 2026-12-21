package de.tum.cit.aet.hephaestus.mentor.proxy.dto;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmittedProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class AdmissionResponseDTOTest {
    @Test
    void shouldSerializeTheAdmissionAndItsRoutingForTheSharedRunnerFixture() throws Exception {
        var mapper = JsonMapper.builder().build();
        var resultId = UUID.fromString("30000000-0000-4000-8000-000000000001");
        var problem = new AdmittedProblemDTO(
                UUID.fromString("40000000-0000-4000-8000-000000000001"),
                Severity.MAJOR,
                "The failure is dropped",
                resultId,
                0,
                null,
                "The catch returns without recording the error.",
                List.of(),
                null,
                "Record the failure.",
                true,
                "scheme-1:" + "b".repeat(64));
        var result = new AdmittedResultDTO(
                "handles-errors",
                "42",
                resultId,
                ResultOutcome.NOT_MET,
                "The failure is dropped",
                "The catch returns without recording the error.",
                mapper.readTree("{\"citations\":[]}"),
                null,
                new HostCoverage(true, null, 1, 0, 0, List.of()),
                List.of(problem),
                true,
                true);
        var response = new AdmissionResponseDTO(
                AdmissionResponseDTO.CONTRACT_VERSION,
                UUID.fromString("10000000-0000-4000-8000-000000000001"),
                UUID.fromString("20000000-0000-4000-8000-000000000001"),
                0,
                "a".repeat(64),
                List.of(result),
                List.of(new AdmissionResponseDTO.Withheld("names-things", "42", "NO_EVIDENCE")));
        try (var fixture = Objects.requireNonNull(getClass().getResourceAsStream("/agent/admission-response.json"))) {
            assertThat(mapper.readTree(mapper.writeValueAsString(response))).isEqualTo(mapper.readTree(fixture));
        }
    }
}
