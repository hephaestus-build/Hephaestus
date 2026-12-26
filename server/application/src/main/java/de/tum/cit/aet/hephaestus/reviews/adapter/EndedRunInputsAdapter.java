package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.workflows.spi.EndedRunInputs;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class EndedRunInputsAdapter implements EndedRunInputs {
    private final ReviewAttemptCustody custody;

    @Override
    public void releaseEnded() {
        custody.releaseEnded();
    }
}
