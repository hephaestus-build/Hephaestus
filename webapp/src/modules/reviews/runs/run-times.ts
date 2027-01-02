import {
	isOpen,
	type LiveReviewData,
	type RunStep,
	spanSeconds,
	type WorkflowRun,
} from "./shared/live-review";

/** The steps that work now, deepest first, so the name says what is read or asked. */
export function activeSteps(steps: readonly RunStep[]): RunStep[] {
	return steps.flatMap((step) => {
		if (step.state !== "running" && step.state !== "waiting") {
			return [];
		}
		const inner = activeSteps(step.steps ?? []);
		return inner.length > 0 ? inner : [step];
	});
}

export function axisOf(data: LiveReviewData, now: number) {
	const start = (data.startedAt ?? data.queuedAt).getTime();
	const ends = data.runs.map((run) => run.span?.end ?? now);
	const end = data.endedAt?.getTime() ?? Math.max(start, ...ends);
	return { start, end: Math.max(end, start + 1) };
}

export interface StepInRun {
	run: WorkflowRun;
	step: RunStep;
	/** The step that holds it. */
	inside?: RunStep;
}

/** Each step of a run. A step stands after the steps that it holds. */
function stepsOf(run: WorkflowRun, steps = run.steps, inside?: RunStep): StepInRun[] {
	return steps.flatMap((step) => [...stepsOf(run, step.steps ?? [], step), { run, step, inside }]);
}

/**
 * The failed step with the earliest recorded end. When a step and the step that holds it
 * ended at the same time, the inner step is first: it is the cause.
 */
export function firstFailure(runs: readonly WorkflowRun[]) {
	let first: (StepInRun & { at: number }) | undefined;
	for (const found of runs.flatMap((run) => stepsOf(run))) {
		const at = found.step.span?.end;
		if (
			found.step.state === "failed" &&
			at !== undefined &&
			(first === undefined || at < first.at)
		) {
			first = { ...found, at };
		}
	}
	return first;
}

/**
 * The waiting step that took longest. A wait that is still open counts up to now.
 * Less than a second is no wait.
 */
export function longestWait(runs: readonly WorkflowRun[], now: number) {
	let longest: (StepInRun & { seconds: number; open: boolean }) | undefined;
	for (const found of runs.flatMap((run) => stepsOf(run))) {
		const { kind, span, state } = found.step;
		const open = span?.end === undefined;
		if (kind !== "wait" || span === undefined || (open && !isOpen(state))) {
			continue;
		}
		const seconds = spanSeconds(span, now);
		if (seconds >= 1 && seconds > (longest?.seconds ?? 0)) {
			longest = { ...found, seconds, open };
		}
	}
	return longest;
}
