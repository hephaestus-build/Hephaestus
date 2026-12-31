package de.tum.cit.aet.hephaestus.aimodels.runtime;

import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallLimit;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ObjectNode;

/** Whether one more call fits into the limits of its pool. */
final class CallCapacity {
    private CallCapacity() {}

    static boolean fits(
            LlmCallPoolRepository.Admission limits,
            LlmUsageEventRepository.Capacity used,
            boolean review,
            int input,
            int output) {
        return hasRoom(limits, used, review)
                && !exceeds(limits.getRequestsPerMinute(), used.getCalls() + 1L)
                && !exceeds(limits.getInputTokensPerMinute(), used.getInputs() + input)
                && !exceeds(limits.getOutputTokensPerMinute(), used.getOutputs() + output)
                && !exceeds(limits.getTokensPerMinute(), used.getInputs() + used.getOutputs() + input + output);
    }

    /** What the settlement needs to teach the pool its limit. */
    static void observe(
            ObjectNode request,
            LlmCallPoolRepository.Admission limits,
            LlmUsageEventRepository.Capacity used,
            boolean review) {
        var mark = limits.getThrottleMark();
        if (mark != null) request.put("throttleMark", mark.longValue());
        int limit = LlmCallLimit.effective(limits.getLearnedLimit(), limits.getMaxConcurrentCalls());
        if (used.getBusy() + 1 == limit || (review && used.getReviews() + 1 == limit - LlmCallLimit.reserve(limit)))
            request.put("saturated", true);
    }

    static boolean hasRoom(
            LlmCallPoolRepository.Admission limits, LlmUsageEventRepository.Capacity used, boolean review) {
        int limit = LlmCallLimit.effective(limits.getLearnedLimit(), limits.getMaxConcurrentCalls());
        return limits.getCooldownMillis() == 0
                && used.getBusy() < limit
                && (!review || (used.getTurn() && used.getReviews() < limit - LlmCallLimit.reserve(limit)));
    }

    /** The admin's limits of the pool can make one answer shorter than the model allows. */
    static int withinPool(int modelOutput, int input, LlmCallPoolRepository.Admission limits) {
        long output = modelOutput;
        Number perCall = limits.getTokensPerCall();
        Number outputPerMinute = limits.getOutputTokensPerMinute();
        Number perMinute = limits.getTokensPerMinute();
        if (perCall != null) output = Math.min(output, perCall.longValue() - input);
        if (outputPerMinute != null) output = Math.min(output, outputPerMinute.longValue());
        if (perMinute != null) output = Math.min(output, perMinute.longValue() - input);
        return (int) Math.max(output, 0);
    }

    private static boolean exceeds(@Nullable Number maximum, long actual) {
        return maximum != null && actual > maximum.longValue();
    }
}
