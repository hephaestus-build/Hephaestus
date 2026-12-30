import type { ActivityCounts, ActivityPersonDetail, UserInfo } from "@/api/types.gen";

const quiet = {
	activeWeeks: 4,
	comments: 6,
	contributions: 5,
	issuesOpened: 1,
	peopleHelped: 2,
	pullRequestsMerged: 2,
	pullRequestsOpened: 3,
	pullRequestsReviewed: 1,
} satisfies ActivityCounts;
const breakdown = {
	approvals: 1,
	changeRequests: 0,
	codeComments: 2,
	commentReviews: 0,
	discussionComments: 4,
	issuesClosed: 0,
	pullRequestsClosed: 0,
};

export function activityFor(person: UserInfo, from: Date, to: Date): ActivityPersonDetail {
	return {
		actionSeries: { days: [], weeks: [] },
		from,
		to,
		kind: "PERSON",
		person,
		counts: quiet,
		breakdown,
		weeks: [],
		repositories: [],
	};
}
