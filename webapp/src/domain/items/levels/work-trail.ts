import { type HistoryState, useLocation, useRouter } from "@tanstack/react-router";

import {
	detailEntryState,
	detailStackKey,
	parseDetailStack,
} from "@/components/patterns/details/drawer/detail-stack";

import {
	placeWorkLevel,
	WORK_LEVEL_KINDS,
	type WorkLevel,
	type WorkLevelKind,
} from "./level-kinds";

/** The trail names the last steps across. The ones before are still behind the browser's Back. */
export const WORK_TRAIL_MAX = 7;

export interface WorkLevelStep {
	/** The stack after the step, as `kind:id`. */
	detail: string[];
	/** The state of the history entry that the step adds, from the state of the entry it leaves. */
	state: (previous: HistoryState) => HistoryState;
}

/**
 * The history entries that a link to `levels` adds over the stack `current`, one for each level
 * that changes the stack. `placeWorkLevel` says where a level goes. A step that takes no level away
 * is a push, so closing the level goes back. A step that takes levels away is a step across: its
 * entry is not a push, and it adds what it replaced to the trail of the entry it leaves, so the
 * trail of an entry is the run of steps across right behind it, one history entry each.
 *
 * The trail names the item that went, because a part has a name only beside its item. With no item
 * among the levels that went, it names the one that was in front.
 */
export function workLevelSteps(
	current: readonly string[],
	levels: readonly WorkLevel[],
): WorkLevelStep[] {
	const steps: WorkLevelStep[] = [];
	let next = [...current];
	for (const level of levels) {
		const open = next;
		const detail = placeWorkLevel(parseDetailStack(open, WORK_LEVEL_KINDS), level).stack.map(
			detailStackKey,
		);
		const kept = detail.findIndex((key, index) => open[index] !== key);
		const went = open.slice(kept === -1 ? detail.length : kept);
		const placed = detail.at(-1) === detailStackKey(level);
		const inFront = went.length === 0 && detail.length === open.length;
		// A part with no item to belong to is not placed.
		if (!placed || inFront) {
			continue;
		}
		const [item] = parseDetailStack(went, ["item"]);
		const replaced = item === undefined ? went.at(-1) : detailStackKey(item);
		steps.push({ detail, state: stepState(replaced) });
		next = detail;
	}
	return steps;
}

/** A push when nothing was replaced. Else an entry that puts `replaced` on the trail it leaves. */
function stepState(replaced: string | undefined): WorkLevelStep["state"] {
	return (previous) =>
		replaced === undefined
			? detailEntryState(previous, true, false)
			: {
					...detailEntryState(previous, false, false),
					workTrail: [...(previous.workTrail ?? []), replaced].slice(-WORK_TRAIL_MAX),
				};
}

/**
 * The trail of the history entry the reader is on, oldest first, and the way back to one of its
 * levels. A level of a kind that the page does not render is left out, and the others keep their
 * distance.
 */
export function useWorkTrail<TKind extends WorkLevelKind>(kinds: readonly TKind[]) {
	const router = useRouter();
	const keys = useLocation({ select: (location) => location.state.workTrail }) ?? [];
	const steps = keys.flatMap((key, index) => {
		const [level] = parseDetailStack([key], kinds);
		return level === undefined ? [] : [{ level, back: keys.length - index }];
	});
	return {
		trail: steps.map(({ level }) => level),
		backTo: (index: number) => {
			const step = steps[index];
			if (step !== undefined) {
				router.history.go(-step.back);
			}
		},
	};
}
