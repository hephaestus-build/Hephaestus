package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ItemTraceDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.TraceQuestionDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.ItemReviews;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ItemTraces {
    private final ItemReviews records;

    public ItemTraceDTO trace(long ws, long itemId, long readerAccountId) {
        var item = records.requireItem(ws, itemId);
        var history = records.history(ws, itemId, readerAccountId);
        return new ItemTraceDTO(
                item,
                records.eventsForAdmin(ws, itemId, PageRequest.ofSize(100), readerAccountId)
                        .getContent(),
                history.reviews(),
                history.questions().stream().map(TraceQuestionDTO::of).toList());
    }
}
