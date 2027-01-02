package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * A budget request that does not say which choice it makes: an amount, or {@code unlimited: true}. Nothing changed. A
 * null amount alone no longer means no limit, so an older client cannot remove a limit by accident.
 */
public class BudgetChoiceRequiredException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    BudgetChoiceRequiredException() {
        super(
                HttpStatus.UNPROCESSABLE_CONTENT,
                ProblemType.BUDGET_CHOICE_REQUIRED.problem(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "Choose a budget",
                        "Send a monthly amount in monthlyBudgetUsd, or unlimited: true for no limit. Nothing changed."),
                null);
    }
}
