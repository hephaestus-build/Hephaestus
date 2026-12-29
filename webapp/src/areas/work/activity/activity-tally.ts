import { millisecondsInWeek } from "date-fns/constants";
import type {
	ActivityBreakdown,
	ActivityCounts,
	ActivityPersonDetail,
	ActivityRepositoryCounts,
	ActivitySparklineWeek,
	ActivitySummary,
} from "@/api/types.gen";

import type { ActivityKind } from "./activity-kind-defs";

/**
 * How often each kind of activity happened, and the counts that no sum of kinds gives: each pull
 * request reviewed once, and Contributions.
 */
export type ActivityTally = Record<ActivityKind, number> &
	Pick<ActivityCounts, "contributions" | "pullRequestsReviewed" | "comments">;

export interface ActivityWeek {
	/** The actual UTC Monday instant used by the server to group activity. */
	start: Date;
	tally: ActivityTally;
	/** The ledger does not establish that a quiet week is complete. */
	incomplete?: boolean;
}

/** One person's activity in a period: in total, every week of it, and by repository. */
export interface ActivityOverview {
	tally: ActivityTally;
	weeks: ActivityWeek[];
	repositories: ActivityRepositoryCounts[];
}

export function tallyOf(
	counts: Pick<
		ActivityCounts,
		| "pullRequestsOpened"
		| "pullRequestsMerged"
		| "pullRequestsReviewed"
		| "issuesOpened"
		| "comments"
		| "contributions"
	>,
	breakdown: ActivityBreakdown,
): ActivityTally {
	return {
		PULL_REQUEST_OPENED: counts.pullRequestsOpened,
		PULL_REQUEST_MERGED: counts.pullRequestsMerged,
		PULL_REQUEST_CLOSED: breakdown.pullRequestsClosed,
		REVIEW_APPROVED: breakdown.approvals,
		REVIEW_CHANGES_REQUESTED: breakdown.changeRequests,
		REVIEW_COMMENTED: breakdown.commentReviews,
		COMMENTED: breakdown.discussionComments,
		CODE_COMMENTED: breakdown.codeComments,
		ISSUE_OPENED: counts.issuesOpened,
		ISSUE_CLOSED: breakdown.issuesClosed,
		contributions: counts.contributions,
		pullRequestsReviewed: counts.pullRequestsReviewed,
		comments: counts.comments,
	};
}

const EMPTY_TALLY = tallyOf(
	{
		comments: 0,
		contributions: 0,
		issuesOpened: 0,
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

export function overviewOf(detail: ActivityPersonDetail): ActivityOverview {
	const counted = new Map(
		detail.weeks.map((week) => [week.start.getTime(), tallyOf(week.counts, week.breakdown)]),
	);
	return {
		tally: tallyOf(detail.counts, detail.breakdown),
		weeks: weekStarts(detail.from, detail.to).map((start) => ({
			start,
			tally: counted.get(start.getTime()) ?? EMPTY_TALLY,
		})),
		repositories: detail.repositories,
	};
}

export function workspaceTally(counts: ActivitySummary["total"]): ActivityTally {
	return tallyOf(
		{
			...counts,
			contributions: counts.pullRequestsOpened + counts.pullRequestsReviewed + counts.issuesOpened,
		},
		counts.breakdown,
	);
}

export function workspaceOverview(detail: ActivitySummary): ActivityOverview {
	const recorded = new Map(
		detail.weeks.flatMap((week) =>
			week.start === undefined ? [] : [[week.start.getTime(), workspaceTally(week)] as const],
		),
	);
	const completeFrom =
		detail.coverage.completeRepositories === detail.coverage.totalRepositories
			? detail.coverage.since
			: undefined;
	return {
		tally: workspaceTally(detail.total),
		repositories: [],
		weeks: weekStarts(detail.from, detail.to).map((start) => ({
			start,
			tally: recorded.get(start.getTime()) ?? EMPTY_TALLY,
			incomplete:
				completeFrom === undefined ||
				Math.max(start.getTime(), detail.from.getTime()) < completeFrom.getTime(),
		})),
	};
}

/**
 * The published contributions of every week of the span, oldest first, as a chart's rows: each
 * keyed by its UTC start like an overview's week. A week the server left out had none.
 */
export function contributionWeekRows(
	weeks: readonly ActivitySparklineWeek[],
	span: { from: Date; to: Date },
): { start: number; count: number }[] {
	const counted = new Map(weeks.map((week) => [week.start.getTime(), week.contributions]));
	return weekStarts(span.from, span.to).map((start) => ({
		start: start.getTime(),
		count: counted.get(start.getTime()) ?? 0,
	}));
}

/**
 * Every week the span touches, from the one that holds `from` to the one before `to`. The server
 * lists only weeks with activity, so a quiet week must still get its place on a chart.
 */
export function weekStarts(from: Date, to: Date): Date[] {
	if (from.getTime() >= to.getTime()) {
		return [];
	}
	const daysSinceMonday = (from.getUTCDay() + 6) % 7;
	let start = Date.UTC(
		from.getUTCFullYear(),
		from.getUTCMonth(),
		from.getUTCDate() - daysSinceMonday,
	);
	const starts: Date[] = [];
	while (start < to.getTime()) {
		starts.push(new Date(start));
		start += millisecondsInWeek;
	}
	return starts;
}
