import type { ReviewStep } from "@/api/types.gen";
import { minutesBefore, secondsAfter } from "@/stories/story-clock";

const STARTED = minutesBefore(30);

/** One successful step of the first attempt, at the top; its id is its path. */
export function reviewStep(path: string, overrides: Partial<ReviewStep> = {}): ReviewStep {
	const segments = path.split("/");
	return {
		id: path,
		jobId: "bbbbbbbb-0000-0000-0000-000000000001",
		attempt: 0,
		path,
		parentPath: segments.length === 1 ? null : segments.slice(0, -1).join("/"),
		name: (segments.at(-1) ?? path).replace(/\[\d+\]$/u, ""),
		label: null,
		kind: "AGENT",
		practice: null,
		state: "SUCCEEDED",
		reason: null,
		startedAt: STARTED,
		endedAt: secondsAfter(STARTED, 41),
		contents: "STORED",
		...overrides,
	};
}

/** One workflow that checks two practices with one shared read. */
export const reviewSteps: ReviewStep[] = [
	reviewStep("check-change[1]", { kind: "WORKFLOW", endedAt: secondsAfter(STARTED, 86) }),
	reviewStep("check-change[1]/read-linked-issue", {
		label: "Reading the linked issue",
		kind: "READ",
		endedAt: secondsAfter(STARTED, 2),
	}),
	reviewStep("check-change[1]/check-practice[2]", {
		practice: { slug: "names-linked-issue", name: "Name the linked issue" },
		startedAt: secondsAfter(STARTED, 2),
		endedAt: secondsAfter(STARTED, 43),
	}),
	reviewStep("check-change[1]/check-practice[3]", {
		practice: { slug: "says-how-to-verify", name: "Say how to verify the change" },
		startedAt: secondsAfter(STARTED, 43),
		endedAt: secondsAfter(STARTED, 85),
	}),
];
