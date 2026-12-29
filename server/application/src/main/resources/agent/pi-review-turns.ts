// What a practice session may spend, and when it should record what it owes.
// Pure rules, so a test can call them; pi-runner.ts reads the workspace at module scope.

/**
 * Model calls, output tokens and input tokens: what a session may spend, or what it has spent. Input tokens are what
 * each call read anew: its uncached input and its cache writes, not the cache reads of a prompt already sent.
 */
export interface Work {
	modelCalls: number;
	outputTokens: number;
	inputTokens: number;
}

/**
 * Calls kept for recording: a refused submission needs one call to read what the refusal names and one to submit again,
 * and one call is to spare.
 */
export const RECORD_CALL_RESERVE = 4;

/**
 * Whether the turn should record now: the reserve of model calls left, no more output tokens left than writing what it
 * still owes takes at the pace the session has shown, or no more input tokens left than two calls of the size of
 * its last whole prompt. A call whose cache the model evicted reads its whole prompt anew, so the reserve assumes it.
 */
export function shouldRecordNow(
	used: Work,
	budget: Work,
	unrecorded: number,
	tokensPerProblem: number,
	lastPromptTokens: number,
): boolean {
	return (
		budget.modelCalls - used.modelCalls <= RECORD_CALL_RESERVE ||
		budget.outputTokens - used.outputTokens <= Math.max(0, unrecorded) * tokensPerProblem ||
		budget.inputTokens - used.inputTokens <= 2 * lastPromptTokens
	);
}

/**
 * Whether a turn that must record can still read once after a refusal: the submission that follows needs a call, the
 * output tokens to write what is owed, and input tokens left when the read call reads its whole prompt anew.
 */
export function canReadBeforeSubmitting(
	used: Work,
	budget: Work,
	unrecorded: number,
	tokensPerProblem: number,
	lastPromptTokens: number,
): boolean {
	return (
		budget.modelCalls - used.modelCalls >= 2 &&
		budget.outputTokens - used.outputTokens > Math.max(1, unrecorded) * tokensPerProblem &&
		budget.inputTokens - used.inputTokens > lastPromptTokens
	);
}

/** What a turn has spent, in the dimensions of its budget. */
export function workOf(turn: { calls: number; outputTokens: number; inputTokens: number }): Work {
	return { modelCalls: turn.calls, outputTokens: turn.outputTokens, inputTokens: turn.inputTokens };
}

/** Whether the turn has spent its budget: it ends after the model call in flight, never within it. */
export function spent(work: Work, budget: Work): boolean {
	return (
		work.modelCalls >= budget.modelCalls ||
		work.outputTokens >= budget.outputTokens ||
		work.inputTokens >= budget.inputTokens
	);
}

/** The practice's opening states its call budget once; callsLeftText gives the count before each later call. */
export function callBudgetText(budget: Work): string {
	return `You have ${budget.modelCalls} model calls for this practice, and no more. Before each call you read how many are left.`;
}

/** How a calls-left count begins, so a provider hook can tell it from the stored conversation. */
export const CALLS_LEFT = "Model calls left for this practice:";

/** How many model calls the practice has left, for the request of its next call; null before its first call or after its last. */
export function callsLeftText(calls: number, budget: Work): string | null {
	const left = budget.modelCalls - calls;
	return calls === 0 || left <= 0 ? null : `${CALLS_LEFT} ${left} of ${budget.modelCalls}.`;
}

/** The tools that write a result. Once a turn must record, it gets no other. */
const RECORDING_TOOLS: ReadonlySet<string> = new Set([
	"submit_result",
	"upsert_problem",
	"remove_problem",
	"read_problem",
]);

/**
 * The outcome that submit_result takes for a review that ends without a result because its budget did. It is no result
 * outcome: the review's practice is not reached, and nothing is recorded for it.
 */
export const NO_RESULT = "NOT_REACHED";
export const NO_ACCESS = "NO_ACCESS";

/** What a turn that must record does with what it read and what it did not. */
export const RECORD_WHAT_WAS_READ =
	"Submit what the inspected evidence supports for this session's practice with submit_result. " +
	"Submit NOT_MET with each problem that you confirmed, and name in evidence.openQuestions what you did not read that " +
	"the criterion depends on. Submit another outcome only when what you read decides it. When you confirmed no problem " +
	`and what you did not read could change the outcome, submit ${NO_RESULT}: the review then ends without a result. ` +
	"What you did not read is never a reason for COULD_NOT_DETERMINE.";

/**
 * Why a tool call is refused while the turn must record, or undefined. The host holds every model to this: not every
 * provider can require a tool, and a model that may still read can spend its last calls on reading and record nothing.
 */
export function refusedWhileRecording(toolName: string, recordOnly: boolean): string | undefined {
	return recordOnly && !RECORDING_TOOLS.has(toolName)
		? `This review must write its result now, so ${toolName} did not run. ${RECORD_WHAT_WAS_READ}`
		: undefined;
}

export function missingSlugs(all: readonly string[], observed: readonly string[]): string[] {
	const seen = new Set(observed);
	return all.filter((slug) => !seen.has(slug));
}
