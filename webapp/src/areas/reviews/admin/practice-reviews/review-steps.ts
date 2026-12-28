import type { ReviewStep } from "@/api/types.gen";

/** One step, with the steps inside it. */
export interface ReviewStepNode {
	step: ReviewStep;
	/**
	 * Which round of its loop it is, or which run of its workflow, counted from 1. Undefined where there is no other one,
	 * or a practice tells them apart.
	 */
	round: number | undefined;
	children: ReviewStepNode[];
}

const ROUND = /\[\d+\]$/u;

/** The paths of the rounds of each loop. The server counts over all steps, so only their order has a meaning. */
function roundsByLoop(steps: readonly ReviewStep[]): ReadonlyMap<string, readonly string[]> {
	const loops = new Map<string, string[]>();
	for (const step of steps) {
		const rounds = loops.get(loopOf(step)) ?? [];
		if (!rounds.includes(step.path)) {
			loops.set(loopOf(step), [...rounds, step.path]);
		}
	}
	return loops;
}

function roundOf(step: ReviewStep, loops: ReadonlyMap<string, readonly string[]>) {
	const rounds = loops.get(loopOf(step)) ?? [];
	return step.practice === null && rounds.length > 1 ? rounds.indexOf(step.path) + 1 : undefined;
}

const loopOf = (step: ReviewStep) => pathOf(step).replace(ROUND, "");

const pathOf = (step: ReviewStep) => `${step.jobId} ${step.path}`;

/**
 * Puts each step under its parent, which can have started later: a new attempt starts the parent again and keeps a model
 * step that finished. A step whose parent the list does not hold stays at the top, so no step is lost.
 */
export function stepTree(steps: readonly ReviewStep[]): ReviewStepNode[] {
	const loops = roundsByLoop(steps);
	const nodes = new Map(
		steps.map((step): [string, ReviewStepNode] => [
			pathOf(step),
			{ step, round: roundOf(step, loops), children: [] },
		]),
	);
	const top: ReviewStepNode[] = [];
	for (const node of nodes.values()) {
		const { jobId, parentPath } = node.step;
		const parent = parentPath === null ? undefined : nodes.get(`${jobId} ${parentPath}`);
		(parent?.children ?? top).push(node);
	}
	return top;
}
