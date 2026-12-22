package de.tum.cit.aet.hephaestus.reviews.scan;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.scan.dto.RepositoryReviewRequestDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class ScanBudgetInputTest extends BaseUnitTest {
    @Test
    void shouldValidateBoundedPlainDecimalBudgetsAtTheRequestBoundary() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            for (var valid : List.of("0.0001", "100000"))
                assertThat(validator.validate(
                                new RepositoryReviewRequestDTO("1", new BigDecimal(valid))))
                        .isEmpty();
            for (var invalid : List.of("0", "-1", "100001", "0.00001"))
                assertThat(validator.validate(
                                new RepositoryReviewRequestDTO("1", new BigDecimal(invalid))))
                        .anyMatch(v -> v.getPropertyPath().toString().equals("budgetUsd"));
        }
    }
}
