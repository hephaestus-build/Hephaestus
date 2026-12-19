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

/** Calls kept for recording: a refused submission needs a second call to correct it. */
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

/** What a turn that must record does with what it read and what it did not. */
export const RECORD_WHAT_WAS_READ =
	"Submit what the inspected evidence supports for this session's practice with submit_result: each problem that you " +
	"confirmed, and in evidence.openQuestions what you did not read that the criterion depends on. Answer MET only when " +
	"what you read decides the criterion, and COULD_NOT_DETERMINE when what you did not read could change the outcome.";

/**
 * Why a tool call is refused while the turn must record, or undefined. The host holds every model to this: not every
 * provider can require a tool, and a model that may still read can spend its last calls on reading and record nothing.
 */
export function refusedWhileRecording(toolName: string, recordOnly: boolean): string | undefined {
	return recordOnly && !RECORDING_TOOLS.has(toolName)
		? `This practice has no calls left for reading, so ${toolName} did not run. ${RECORD_WHAT_WAS_READ}`
		: undefined;
}

export function missingSlugs(all: readonly string[], observed: readonly string[]): string[] {
	const seen = new Set(observed);
	return all.filter((slug) => !seen.has(slug));
}
