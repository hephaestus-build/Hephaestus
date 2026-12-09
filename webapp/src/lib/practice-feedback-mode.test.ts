import { describe, expect, it } from "vitest";

import type { FeedbackModeAssignment } from "@/api/types.gen";

import {
	feedbackModeCounts,
	feedbackModeDistribution,
	feedbackModeDistributionSentence,
	feedbackModeSourceOf,
	feedbackModeSourceSentence,
	feedbackModeTotal,
	workCopyOffSentence,
} from "./practice-feedback-mode";

const rollup = { off: 1, onRequest: 1, approveFirst: 2, automatic: 1, automaticWorkCopyOff: 0 };

describe("the workspace summary", () => {
	it("drops the feedback modes the rollup sends at zero, and keeps ladder order", () => {
		expect(
			feedbackModeDistribution({ OFF: 3, ON_REQUEST: 0, APPROVE_FIRST: 0, AUTOMATIC: 1 }).map(
				({ feedbackMode }) => feedbackMode,
			),
		).toStrictEqual(["OFF", "AUTOMATIC"]);
	});

	it("reads as a sentence for the live region, not as middot-separated fragments", () => {
		expect(feedbackModeDistributionSentence(feedbackModeCounts(rollup))).toBe(
			"5 practices: 1 set to off, 1 set to on request, 2 set to approve first and 1 set to automatic.",
		);
	});

	it("counts an Automatic practice whose work copy is off as Automatic, and says it posts nothing", () => {
		const counts = feedbackModeCounts({ ...rollup, automatic: 1, automaticWorkCopyOff: 2 });
		expect(counts.AUTOMATIC).toBe(3);
		expect(workCopyOffSentence(2)).toBe("2 automatic practices post nothing on the work.");
		expect(workCopyOffSentence(1)).toBe("1 automatic practice posts nothing on the work.");
		expect(workCopyOffSentence(0)).toBe("");
	});

	it("says something rather than nothing for a workspace with no practices", () => {
		const none = feedbackModeCounts({
			off: 0,
			onRequest: 0,
			approveFirst: 0,
			automatic: 0,
			automaticWorkCopyOff: 0,
		});
		expect(feedbackModeDistributionSentence(none)).toBe("No practices yet.");
		expect(feedbackModeTotal(none)).toBe(0);
	});
});

const inherited = (source: FeedbackModeAssignment["source"]): FeedbackModeAssignment => ({
	effective: "OFF",
	override: null,
	source,
	workCopyEnabled: true,
	workCopyInEffect: true,
});

describe("feedbackModeSourceOf", () => {
	it("names where an inherited feedback mode comes from", () => {
		expect(
			feedbackModeSourceSentence(feedbackModeSourceOf(inherited("GROUP"), "PRACTICE", "Testing")),
		).toBe("Follows Testing");
		expect(
			feedbackModeSourceSentence(
				feedbackModeSourceOf(inherited("INSTANCE"), "PRACTICE", "Testing"),
			),
		).toBe("Follows the workspace default");
	});

	it("reads a feedback mode chosen at this level as chosen", () => {
		const chosen: FeedbackModeAssignment = {
			effective: "OFF",
			override: "OFF",
			source: "PRACTICE",
			workCopyEnabled: true,
			workCopyInEffect: true,
		};
		expect(feedbackModeSourceOf(chosen, "PRACTICE", null)).toStrictEqual({
			kind: "chosen",
		});
	});
});
