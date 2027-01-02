import type { Outcome } from "./outcome-defs";

const labels = new Map([
	["queued", "Queued"],
	["waiting", "Waiting"],
	["running", "Running"],
	["failed", "Failed"],
	["finished", "Finished"],
	["ended", "Ended"],
	["blocked", "Blocked"],
	["canceled", "Canceled"],
	["notTaken", "Skipped"],
	["reused", "Reused"],
]);
export function runState(state: string) {
	return labels.get(state) ?? "Unknown";
}

const reasons = new Map([
	["INELIGIBLE", "The work did not qualify for this check."],
	["WITHHELD", "The information was withheld."],
	["SUPERSEDED", "Newer work replaced this check."],
	["UNSUPPORTED", "This source does not support the request."],
	["UNCERTAIN", "The provider could not confirm what happened."],
	["NO_RESULT", "The check ended without a result."],
	["DUPLICATE_RESULT", "The check returned more than one result."],
	["BAD_TARGET", "The answer referred to a different practice or item."],
	["CONTRADICTION", "The answer contradicted the evidence."],
	["TIME_LIMIT", "The time limit was reached."],
	["BUDGET_REACHED", "The budget limit was reached."],
	["WAIT_EXPIRED", "The wait ended before a reply arrived."],
	["BAD_QUOTE", "The quoted text did not match the source."],
	["WORKFLOW_FAILED", "The workflow could not finish this step."],
	["TOO_LONG", "The answer exceeded its length limit."],
	["INVALID_FIELD", "A field in the answer did not meet the requirements."],
	["INVALID_JSON", "The answer could not be read as JSON."],
	["INVALID_READ", "The read request was invalid."],
	["ANSWER_TOO_LONG", "The answer exceeded its length limit."],
	["UNAVAILABLE", "The source was unavailable."],
	["INCOMPLETE", "The read was incomplete."],
	["STOPPED", "The run was stopped."],
	["PROVIDER_FAILED", "The model provider could not complete the request."],
	["INVALID_ANSWER", "The answer did not meet the requirements."],
	["MODEL_UNBOUND", "The workflow needs a model."],
	["RESOURCE_LIMIT", "The workflow reached a resource limit."],
	["UNPROVEN_ABSENCE", "The search did not establish that the item was missing."],
	["EXPIRED", "The evidence expired."],
	["ERASED", "The evidence was removed."],
]);
export function runReason(reason: string | null | undefined) {
	return reason == null ? undefined : (reasons.get(reason) ?? "The reason is unavailable.");
}
/** A stored refusal holds a code, or the sentence that the model received. */
export function refusalReason(reason: string) {
	return reasons.get(reason) ?? reason;
}
export function outcome(value: string | null | undefined): Outcome | undefined {
	if (
		value === "MET" ||
		value === "NOT_MET" ||
		value === "COULD_NOT_DETERMINE" ||
		value === "DOES_NOT_APPLY"
	) {
		return value;
	}
	return undefined;
}
