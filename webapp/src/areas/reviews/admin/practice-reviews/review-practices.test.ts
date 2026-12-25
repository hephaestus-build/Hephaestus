import { describe, expect, it } from "vitest";

import type { PracticeScriptRun, ReviewDetail, ReviewPractice } from "@/api/types.gen";

import {
	resultCounts,
	reviewDetailBackingOff,
	reviewDetailCompleted,
	reviewDetailQueued,
	reviewPracticeScripts,
	reviewTraceOf,
} from "./fixtures";
import {
	NO_RECORD_OF_ITS_RUN,
	onlyObservation,
	plannedPractice,
	reviewElapsedMs,
	REUSED_OBSERVATION,
	waitToStart,
} from "./review-practices";

function firstPractice(): ReviewPractice {
	const [practice] = reviewDetailCompleted.practices;
	if (practice === undefined) {
		throw new Error("The completed review must have a practice");
	}
	return practice;
}

const first = firstPractice();
const { createdAt } = reviewDetailCompleted;
const after = (seconds: number) => new Date(createdAt.getTime() + seconds * 1000);

const none = resultCounts([]);
const RUNNING = { ...reviewDetailCompleted, status: "RUNNING" } as const;

function planned(
	practice: Partial<ReviewPractice>,
	review: Pick<ReviewDetail, "createdAt" | "kind" | "status" | "runtime"> = reviewDetailCompleted,
) {
	return plannedPractice(review, { ...first, ...practice });
}

const run = (over: Partial<PracticeScriptRun>): PracticeScriptRun => ({
	...reviewPracticeScripts.builtIn,
	...over,
});

describe("why a practice stands where it does", () => {
	it("adds nothing to a practice that finished", () => {
		expect(planned({ status: "DONE", script: reviewPracticeScripts.builtIn }).reason).toBeNull();
	});

	it("says that there is no record of a run that the review lost", () => {
		for (const status of ["QUEUED", "READY", "RUNNING", "FAILED"] as const) {
			expect(planned({ status, script: null }).reason).toBe(NO_RECORD_OF_ITS_RUN);
		}
		// The end of a review withholds what is still open, for the reason why the review stopped.
		const withheld = { status: "WITHHELD", reason: "EXECUTION_FAILED", script: null } as const;
		expect(planned(withheld).reason).toBe(`Running the review failed. ${NO_RECORD_OF_ITS_RUN}`);
		// The end of a scan marks it as done.
		const itemCounts = { listed: 3, reviewed: 0, reused: 0, withheld: 1, notReviewed: 2 };
		expect(planned({ status: "DONE", results: none, script: null, itemCounts }).reason).toBe(
			NO_RECORD_OF_ITS_RUN,
		);
	});

	it.each([
		["had no file to read", { listed: 0, reviewed: 0, reused: 0, withheld: 0, notReviewed: 0 }],
		["had every file withheld", { listed: 2, reviewed: 0, reused: 0, withheld: 2, notReviewed: 0 }],
	])("misses no record where a practice %s", (_case, itemCounts) => {
		expect(planned({ status: "DONE", results: none, script: null, itemCounts }).reason).toBeNull();
	});

	it("says that it kept what an earlier review observed, also while this one runs", () => {
		const itemCounts = { listed: 1, reviewed: 1, reused: 1, withheld: 0, notReviewed: 0 };
		const reused = { status: "DONE", results: none, script: null, itemCounts } as const;
		expect(planned(reused).reason).toBe(REUSED_OBSERVATION);
		expect(planned(reused, RUNNING).reason).toBe(REUSED_OBSERVATION);
	});

	it.each(["ITEM", "MEMBER"] as const)(
		"does not call a practice of level %s unreached where a scan reused everything",
		(level) => {
			// No job ran, and the end of the scan withholds the practice that is still queued.
			const scan = { ...reviewDetailCompleted, kind: "SCAN", runtime: null } as const;
			const practice = {
				level,
				status: "WITHHELD",
				reason: "NOT_RUN",
				script: null,
				results: resultCounts(["MET", "MET", "MET"]),
			} as const;
			const all = { listed: 3, reviewed: 3, reused: 3, withheld: 0, notReviewed: 0 };
			expect(planned({ ...practice, itemCounts: all }, scan).reason).toBe(REUSED_OBSERVATION);
			const some = { listed: 3, reviewed: 2, reused: 2, withheld: 0, notReviewed: 1 };
			expect(planned({ ...practice, itemCounts: some }, scan).reason).toContain(
				NO_RECORD_OF_ITS_RUN,
			);
		},
	);

	it("misses no record of a run that never began", () => {
		const notStarted = { ...reviewDetailCompleted, runtime: { jobs: [] } };
		expect(
			planned({ status: "WITHHELD", reason: "NOT_RUN", script: null }, notStarted).reason,
		).not.toContain(NO_RECORD_OF_ITS_RUN);
		expect(
			planned({ status: "WITHHELD", reason: "CHECKS_PENDING", script: null }).reason,
		).not.toContain(NO_RECORD_OF_ITS_RUN);
	});

	it("does not say that a private outcome is lost", () => {
		expect(planned({ status: "DONE", results: null, script: null }).reason).toBeNull();
	});

	it("says no such thing while the review runs", () => {
		expect(planned({ status: "RUNNING", script: null }, RUNNING).reason).toBe(
			"Being reviewed now.",
		);
		// The status stands before the script's first report, so its end is open and not lost.
		expect(
			planned({ status: "RUNNING", script: reviewPracticeScripts.notFinished }, RUNNING).reason,
		).toBe("Being reviewed now.");
	});

	it("keeps an end that nobody recorded once the review ended", () => {
		expect(planned({ status: "FAILED", script: reviewPracticeScripts.notFinished }).reason).toBe(
			"The review has no record of how the practice script ended.",
		);
	});

	it("says both the practice's own reason and what stopped its script", () => {
		expect(
			planned({
				status: "FAILED",
				reason: "CHECKS_PENDING",
				script: reviewPracticeScripts.outOfTime,
			}).reason,
		).toBe(
			"Not reviewed yet: this practice needs the checks of this commit, and they had not finished. Practice script stopped without a candidate observation: it ran out of time.",
		);
	});

	it("leaves a withheld practice without a reason to the list, which says that none is given", () => {
		expect(planned({ status: "WITHHELD", reason: null, script: null }).reason).toBeNull();
	});
});

describe("the figures of a practice", () => {
	it("counts its start from the request for the review", () => {
		expect(
			planned({ script: run({ startedAt: after(12), durationMs: 5000, reviewModelCalls: 3 }) }),
		).toMatchObject({ startedMs: 12_000, durationMs: 5000, calls: 3 });
	});

	it("leaves out what is not stored", () => {
		expect(
			planned({ script: run({ startedAt: null, durationMs: null, reviewModelCalls: null }) }),
		).toMatchObject({ startedMs: null, durationMs: null, calls: null });
		expect(planned({ script: null })).toMatchObject({
			startedMs: null,
			durationMs: null,
			calls: null,
		});
	});

	it("does not show one run of a practice that read many files as all of it", () => {
		expect(
			planned(
				{ level: "MEMBER", script: run({ startedAt: after(12), reviewModelCalls: 3 }) },
				{ ...reviewDetailCompleted, kind: "SCAN" },
			),
		).toMatchObject({ startedMs: null, durationMs: null, calls: null });
	});
});

describe("the wait before the first practice", () => {
	it("ends when the first job starts", () => {
		expect(waitToStart(reviewDetailCompleted)).toStrictEqual([
			{ label: "Wait to start", startedMs: 0, durationMs: 40_000 },
		]);
	});

	it("goes on while the review is queued", () => {
		expect(waitToStart(reviewDetailQueued)).toStrictEqual([
			{ label: "Wait to start", startedMs: 0, durationMs: null },
		]);
	});

	it("does not go on between two attempts, because the review started before", () => {
		expect(waitToStart(reviewDetailBackingOff)).toStrictEqual([]);
	});

	it("is left out when the first start is no longer known", () => {
		expect(waitToStart({ ...reviewDetailCompleted, runtime: null })).toStrictEqual([]);
	});
});

describe("the time that a review took", () => {
	it("runs to its end, or to now while it has none", () => {
		expect(reviewElapsedMs({ createdAt, completedAt: after(90) }, after(300).getTime())).toBe(
			90_000,
		);
		expect(reviewElapsedMs({ createdAt, completedAt: null }, after(300).getTime())).toBe(300_000);
	});
});

describe("the only observation of a practice", () => {
	const { content } = reviewTraceOf(reviewDetailCompleted);
	if (content === null) {
		throw new Error("The trace of a shown review has content");
	}

	it("comes with the feedback that rests on it, and no other", () => {
		const observation = onlyObservation(content, first);
		expect(observation?.result.practiceSlug).toBe(first.practiceSlug);
		const withOther = {
			...content,
			feedback: {
				...content.feedback,
				onWork: content.feedback.onWork.flatMap((feedback) => [
					feedback,
					{ ...feedback, id: `${feedback.id}-other`, resultIds: ["another-result"] },
				]),
				onPracticePage: [{ id: "page", resultIds: ["another-result"] }],
			},
		};
		expect(onlyObservation(withOther, first)).toStrictEqual({
			...observation,
			onPracticePage: false,
		});
	});

	it("is absent where the practice has several, or its counts are private", () => {
		expect(
			onlyObservation(content, { ...first, results: resultCounts(["MET", "MET"]) }),
		).toBeUndefined();
		expect(
			onlyObservation(content, { ...first, results: resultCounts(["MET", "NOT_MET"]) }),
		).toBeUndefined();
		expect(onlyObservation(content, { ...first, results: null })).toBeUndefined();
	});
});
