package de.tum.cit.aet.hephaestus.reviews.agent.adapter;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.EndedRunInputs;
import de.tum.cit.aet.hephaestus.reviews.agent.context.ReviewAttemptCustody;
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
