import { describe, expect, it } from "vitest";

import { averagePerBucket, weekRows, weeksSummary } from "./activity-buckets";
import { type ActivityTally, tallyOf } from "./activity-tally";

const ZERO = tallyOf(
	{
		activeWeeks: 0,
		comments: 0,
		contributions: 0,
		issuesOpened: 0,
		peopleHelped: 0,
		pullRequestsMerged: 0,
		pullRequestsOpened: 0,
		pullRequestsReviewed: 0,
	},
	{
		approvals: 0,
		changeRequests: 0,
		codeComments: 0,
		commentReviews: 0,
		discussionComments: 0,
		issuesClosed: 0,
		pullRequestsClosed: 0,
	},
);

const week = (day: number, counts: Partial<ActivityTally>) => ({
	start: new Date(Date.UTC(2026, 8, day)),
	tally: { ...ZERO, ...counts },
});

const weeks = [
	week(7, { REVIEW_APPROVED: 1 }),
	week(14, { REVIEW_APPROVED: 2, pullRequestsReviewed: 3 }),
	week(21, { REVIEW_APPROVED: 3, pullRequestsReviewed: 3 }),
	week(28, {}),
];

const tally = { ...ZERO, REVIEW_APPROVED: 6, pullRequestsReviewed: 6 };

/** All of September 2026 and the first days of October. */
const span = { from: new Date(2026, 8, 7), to: new Date(2026, 9, 5) };

describe("weeksSummary", () => {
	it("says the total and the busiest week in numbers, the earliest on a tie", () => {
		expect(
			weeksSummary({ tally, weeks }, span, (counted) => counted.pullRequestsReviewed, {
				one: "code change reviewed",
				many: "code changes reviewed",
			}),
		).toMatch(/^6 code changes reviewed\. Busiest week 14\s*–\s*20 September 2026 \(UTC\), 3$/u);
	});

	it("names no busiest week when nothing happened", () => {
		expect(
			weeksSummary({ tally, weeks }, span, (counted) => counted.ISSUE_OPENED, {
				one: "opened",
				many: "opened",
			}),
		).toBe("0 opened");
	});
});

describe("weekRows", () => {
	it("gives every week a row, zeros included", () => {
		expect(weekRows(weeks, (counted) => counted.REVIEW_APPROVED)).toStrictEqual([
			{ start: weeks[0]?.start.getTime(), count: 1 },
			{ start: weeks[1]?.start.getTime(), count: 2 },
			{ start: weeks[2]?.start.getTime(), count: 3 },
			{ start: weeks[3]?.start.getTime(), count: 0 },
		]);
	});
});

describe("averagePerBucket", () => {
	it("writes one decimal, and nothing over no buckets", () => {
		expect(averagePerBucket(18, 30)).toBe("0.6");
		expect(averagePerBucket(1, 31)).toBe("<0.1");
		expect(averagePerBucket(1, 10)).toBe("0.1");
		expect(averagePerBucket(0, 31)).toBe("0.0");
		expect(averagePerBucket(0, 0)).toBe("0.0");
	});
});
