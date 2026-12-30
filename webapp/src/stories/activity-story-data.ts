import { addMinutes, startOfDay, subDays } from "date-fns";
import { millisecondsInDay, millisecondsInWeek } from "date-fns/constants";
import { isVisibleReference } from "@/lib/item-reference";

import type {
	ActivityAction,
	ActivityLastWork,
	ActivityPeople,
	ActivityPerson,
	ActivityRepository,
	ActivityRepositoryCounts,
	ActivityTeam,
	ActivityWork,
	OpenWork,
	PublicActivity,
	RepositoryInfo,
	Reviewer,
	UserInfo,
	WorkItem,
	WorkItemList,
} from "@/api/types.gen";
import type { ActivityOverviewState } from "@/areas/work/activity/activity-buckets";
import {
	ACTIVITY_KINDS,
	type ActivityKind,
	tallyActions,
} from "@/areas/work/activity/activity-kind-defs";
import { publicPeopleRows } from "@/areas/work/activity/activity-people-rows";
import {
	type ActivityPreset,
	DEFAULT_ACTIVITY_PRESET,
} from "@/areas/work/activity/activity-period";
import { ACTIVITY_RANGE_DEFS } from "@/areas/work/activity/activity-range";
import {
	type ActivityOverview,
	type ActivityTally,
	weekStarts,
} from "@/areas/work/activity/activity-tally";
import type { PeopleTableState } from "@/areas/work/activity/ActivityPeopleTable";
import type { ActivityPeopleState } from "@/areas/work/activity/workspace-people";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";

import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore, minutesBefore, STORY_NOW, earlierToday } from "./story-clock";

// The reader is Ada. Her pull requests are open or merged, never both; and her open work, her tiles
// and her timeline describe the same weeks.

/** No avatar address, so a story never waits on the network and shows the initials. */
function user(id: number, login: string, name: string) {
	return {
		id,
		login,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "person",
			id: String(id),
			title: name,
			nativeLabel: login,
			url: `https://github.com/${login}`,
		}),
	} satisfies UserInfo;
}

export const ada = user(1, "ada", "Ada Lovelace");
export const bob = user(2, "bob", "Bob Brenner");
export const chen = user(3, "chen", "Chen Wei");
export const dana = user(4, "dana", "Dana Okafor");
export const eli = user(5, "eli", "Eli Novak");
export const fay = user(6, "fay", "Fay Iyer");
export const gus = user(7, "gus", "Gus Lindqvist");
export const elodie = user(8, "elodie", "Élodie Brière");

export const hephaestusRepo = {
	id: 10,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "10",
		nativeLabel: "hephaestus-build/Hephaestus",
		path: "hephaestus-build/Hephaestus",
		url: "https://github.com/hephaestus-build/Hephaestus",
	}),
	hiddenFromContributions: false,
} satisfies RepositoryInfo;

export const artemisRepo = {
	id: 11,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "11",
		nativeLabel: "hephaestus-build/Artemis",
		path: "hephaestus-build/Artemis",
		url: "https://github.com/hephaestus-build/Artemis",
	}),
	hiddenFromContributions: false,
} satisfies RepositoryInfo;

const reviewer = (person: UserInfo, state: Reviewer["state"]): Reviewer => ({
	user: person,
	state,
});

function githubWorkReference(
	id: number,
	number: number,
	title: string,
	repository: RepositoryInfo,
	kind: "scm.pull_request" | "scm.issue",
	overrides: Partial<WorkItem>,
) {
	const place = repository.reference;
	if (!isVisibleReference(place) || place.url === undefined) {
		throw new Error("Missing story repository");
	}
	const code = overrides.state ?? "OPEN";
	return exampleReference({
		provider: "GITHUB",
		kind,
		id: String(id),
		nativeLabel: `#${number}`,
		title,
		place,
		url: `${place.url}/${kind === "scm.issue" ? "issues" : "pull"}/${number}`,
		state: { code, name: code.charAt(0) + code.slice(1).toLowerCase() },
		traits: overrides.isDraft === true ? [{ code: "DRAFT", name: "Draft" }] : [],
	});
}

function pullRequest(
	id: number,
	number: number,
	title: string,
	overrides: Partial<WorkItem> = {},
): WorkItem {
	const repository = overrides.repository ?? hephaestusRepo;
	return {
		id,
		type: "PULL_REQUEST",
		reference: githubWorkReference(id, number, title, repository, "scm.pull_request", overrides),
		state: "OPEN",
		isDraft: false,
		repository,
		author: ada,
		createdAt: daysBefore(3),
		updatedAt: hoursBefore(2),
		...overrides,
	};
}

function issue(
	id: number,
	number: number,
	title: string,
	overrides: Partial<WorkItem> = {},
): WorkItem {
	const repository = overrides.repository ?? hephaestusRepo;
	return {
		id,
		type: "ISSUE",
		reference: githubWorkReference(id, number, title, repository, "scm.issue", overrides),
		state: "OPEN",
		isDraft: false,
		repository,
		author: chen,
		createdAt: daysBefore(20),
		updatedAt: daysBefore(2),
		...overrides,
	};
}

// -- Open work -------------------------------------------------------------------------------------

/** Asked of Ada, with nobody's verdict in yet and a failing check. */
export const reviewRequest = pullRequest(100, 2310, "Show open work on the Activity page", {
	author: bob,
	updatedAt: minutesBefore(40),
	checks: "FAILURE",
	reviewers: [reviewer(chen, "COMMENTED"), reviewer(ada, "REQUESTED")],
});

const secondReviewRequest = pullRequest(106, 2318, "Batch the reviewer lookup for open work", {
	author: dana,
	updatedAt: hoursBefore(5),
	reviewers: [reviewer(ada, "REQUESTED"), reviewer(eli, "REQUESTED")],
});

/** Asked of Ada, but already approved: another review would change nothing. */
export const coveredByApproval = pullRequest(107, 2290, "Cache team paths between renders", {
	author: eli,
	reviewDecision: "APPROVED",
	updatedAt: daysBefore(1),
	reviewers: [reviewer(bob, "APPROVED"), reviewer(ada, "REQUESTED")],
});

/**
 * Still listing Ada after she approved it, as GitLab does until the author asks again: her part is
 * done, and it waits with the rest.
 */
const reviewedByAda = pullRequest(114, 2322, "Show the reviewer state beside each avatar", {
	author: chen,
	updatedAt: hoursBefore(9),
	reviewers: [reviewer(ada, "APPROVED"), reviewer(bob, "REQUESTED")],
});

/** Asked of Ada, but a reviewer already asked for changes: the author moves first. */
const coveredByChanges = pullRequest(108, 2296, "Drop the legacy leaderboard read model", {
	author: fay,
	updatedAt: daysBefore(2),
	reviewers: [reviewer(chen, "CHANGES_REQUESTED"), reviewer(ada, "REQUESTED")],
});

export const changesRequestedPullRequest = pullRequest(
	102,
	2301,
	"Retry webhook delivery after a gateway timeout and keep the first failure in the log",
	{
		reviewDecision: "CHANGES_REQUESTED",
		updatedAt: daysBefore(1),
		reviewers: [reviewer(bob, "CHANGES_REQUESTED"), reviewer(chen, "APPROVED")],
	},
);

const failingChecksPullRequest = pullRequest(
	109,
	2312,
	"Pin the Playwright image for the browser suite",
	{
		checks: "FAILURE",
		updatedAt: hoursBefore(3),
		reviewers: [reviewer(dana, "REQUESTED")],
	},
);

/** Approved by more reviewers than the row shows faces for. */
export const approvedPullRequest = pullRequest(
	101,
	2298,
	"Cache the workspace list between loads",
	{
		reviewDecision: "APPROVED",
		reviewers: [
			reviewer(bob, "APPROVED"),
			reviewer(chen, "APPROVED"),
			reviewer(dana, "COMMENTED"),
			reviewer(fay, "APPROVED"),
			reviewer(gus, "APPROVED"),
			reviewer(eli, "REQUESTED"),
		],
	},
);

const waitingPullRequest = pullRequest(
	110,
	2320,
	"Describe the activity buckets in the admin docs",
	{
		updatedAt: hoursBefore(20),
		reviewers: [reviewer(bob, "REQUESTED"), reviewer(chen, "REQUESTED")],
	},
);

export const draftPullRequest = pullRequest(103, 2315, "Workspace activity team filter", {
	isDraft: true,
	repository: artemisRepo,
});

export const assignedIssue = issue(104, 1374, "Document the backup restore drill");

const secondAssignedIssue = issue(111, 1381, "Explain what counts as a review in the user docs", {
	author: bob,
	updatedAt: daysBefore(6),
});

/** Merged, so it is in the timeline and never in the open work. */
export const mergedPullRequest = pullRequest(
	105,
	2294,
	"Show the review decision beside the reviewers",
	{
		state: "MERGED",
	},
);

/** A title as long as a real one gets when someone pastes a stack trace into it. */
export const LONG_TITLE = `Reconcile GitLab approvals with reviews after a force push rewrites the merge request's history, keep the earliest approval when the same reviewer approves twice, ${"and keep counting every comment on code that survives the rewrite ".repeat(3).trim()}, without double counting the ones the provider re-sends on the next sync`;

export const longTitlePullRequest = pullRequest(112, 2325, LONG_TITLE, {
	author: bob,
	reviewers: [reviewer(ada, "REQUESTED")],
});

/**
 * Ada's teams as the server names them: each team's own name, as its provider shows it, with no
 * parent team or organization before it.
 */
const paymentsTeam = {
	id: 21,
	reference: exampleReference({ kind: "team", provider: "GITHUB", id: "21", title: "payments" }),
};
const billingTeam = {
	id: 22,
	reference: exampleReference({
		kind: "team",
		provider: "GITHUB",
		id: "22",
		title: "Billing Reliability",
	}),
};
const developerExperienceTeam = {
	id: 23,
	reference: exampleReference({
		kind: "team",
		provider: "GITHUB",
		id: "23",
		title: "Developer Experience and Tooling",
	}),
};

const teamReviewRequest = pullRequest(115, 2327, "Retire the old sync scheduler", {
	author: eli,
	updatedAt: hoursBefore(4),
	requestedTeams: [developerExperienceTeam],
	reviewers: [reviewer(gus, "COMMENTED")],
});

export const twoTeamsReviewRequest = pullRequest(116, 2329, "Charge retries through one queue", {
	author: fay,
	updatedAt: daysBefore(1),
	requestedTeams: [paymentsTeam, billingTeam],
});

function list(content: WorkItem[], hasMore = false): WorkItemList {
	return { content, hasMore };
}

export const OPEN_WORK: OpenWork = {
	viewerId: ada.id,
	reviewRequests: list([
		reviewRequest,
		secondReviewRequest,
		coveredByApproval,
		coveredByChanges,
		reviewedByAda,
	]),
	teamReviewRequests: list([teamReviewRequest, twoTeamsReviewRequest]),
	pullRequests: list([
		failingChecksPullRequest,
		changesRequestedPullRequest,
		approvedPullRequest,
		waitingPullRequest,
		draftPullRequest,
	]),
	issues: list([assignedIssue, secondAssignedIssue]),
};

export const NOTHING_OPEN: OpenWork = {
	viewerId: ada.id,
	reviewRequests: list([]),
	teamReviewRequests: list([]),
	pullRequests: list([]),
	issues: list([]),
};

/** Nothing asks anything of Ada: her pull requests wait on reviewers, the one request is covered. */
export const ONLY_WAITING: OpenWork = {
	viewerId: ada.id,
	reviewRequests: list([coveredByApproval]),
	teamReviewRequests: list([]),
	pullRequests: list([waitingPullRequest, draftPullRequest]),
	issues: list([]),
};

/** More review requests than the server lists at once. */
export const MANY_REVIEW_REQUESTS: OpenWork = {
	...NOTHING_OPEN,
	reviewRequests: list(
		Array.from({ length: 8 }, (_, index) =>
			pullRequest(
				200 + index,
				2400 + index,
				`Follow-up ${index + 1}: tidy the activity read model`,
				{
					author: bob,
					reviewers: [reviewer(ada, "REQUESTED")],
				},
			),
		),
		true,
	),
};

// -- GitLab ----------------------------------------------------------------------------------------

const projectUrl = "https://gitlab.example.com/aet/pipelines";
export const pipelinesProject = {
	id: 12,
	reference: exampleReference({
		provider: "GITLAB",
		host: "gitlab.example.com",
		kind: "scm.repository",
		id: "12",
		nativeLabel: "aet/pipelines",
		path: "aet/pipelines",
		url: projectUrl,
	}),
	hiddenFromContributions: false,
} satisfies RepositoryInfo;

export function gitLabUser(person: UserInfo): UserInfo {
	const { login, id, reference } = person;
	return {
		id,
		login,
		reference: exampleReference({
			provider: "GITLAB",
			host: "gitlab.example.com",
			kind: "person",
			id: String(id),
			title: isVisibleReference(reference) ? reference.title : undefined,
			nativeLabel: login,
			url: `https://gitlab.example.com/${login}`,
		}),
	};
}

function onGitLab(item: WorkItem): WorkItem {
	const { reference } = item;
	if (!isVisibleReference(reference) || reference.nativeLabel === undefined) {
		throw new Error("Missing story work");
	}
	const merge = item.type === "PULL_REQUEST";
	const number = reference.nativeLabel.slice(1);
	return {
		...item,
		repository: pipelinesProject,
		author: item.author && gitLabUser(item.author),
		reviewers: item.reviewers?.map(({ user: participant, state }) => ({
			user: gitLabUser(participant),
			state,
		})),
		reference: exampleReference({
			provider: "GITLAB",
			host: "gitlab.example.com",
			kind: reference.kind,
			id: String(item.id),
			nativeLabel: `${merge ? "!" : "#"}${number}`,
			title: reference.title,
			place: pipelinesProject.reference,
			state: reference.state,
			traits: reference.traits,
			url: `${projectUrl}/-/${merge ? "merge_requests" : "issues"}/${number}`,
		}),
	};
}

/** A merge request as GitLab numbers it, in a project rather than a repository. */
export const gitLabMergeRequest = onGitLab(
	pullRequest(300, 42, "Split the pipeline into build and test stages", {
		author: bob,
		checks: "FAILURE",
		reviewers: [reviewer(ada, "REQUESTED"), reviewer(chen, "APPROVED")],
	}),
);

export const GITLAB_OPEN_WORK: OpenWork = {
	viewerId: ada.id,
	reviewRequests: list(OPEN_WORK.reviewRequests.content.map(onGitLab)),
	teamReviewRequests: list([]),
	pullRequests: list(OPEN_WORK.pullRequests.content.map(onGitLab)),
	issues: list(OPEN_WORK.issues.content.map(onGitLab)),
};

// -- Repositories and teams ----------------------------------------------------------------------

export const REPOSITORIES: ActivityRepository[] = [hephaestusRepo, artemisRepo].map(
	({ id, reference }) => {
		if (reference.path === undefined) {
			throw new Error("Missing story path");
		}
		return { id, reference, key: reference.path };
	},
);

export const TEAMS: ActivityTeam[] = [
	{
		id: 31,
		key: "platform",
		reference: exampleReference({ kind: "team", provider: "GITHUB", id: "31", title: "Platform" }),
	},
	{
		id: 32,
		key: "payments",
		reference: exampleReference({ kind: "team", provider: "GITHUB", id: "32", title: "Payments" }),
		parentId: 31,
	},
	{
		id: 33,
		key: "web",
		reference: exampleReference({ kind: "team", provider: "GITHUB", id: "33", title: "Web" }),
	},
];

// -- Tallies and weeks ----------------------------------------------------------------------------

const KIND_ZERO: Record<ActivityKind, number> = {
	PULL_REQUEST_OPENED: 0,
	PULL_REQUEST_MERGED: 0,
	PULL_REQUEST_CLOSED: 0,
	REVIEW_APPROVED: 0,
	REVIEW_CHANGES_REQUESTED: 0,
	REVIEW_COMMENTED: 0,
	COMMENTED: 0,
	CODE_COMMENTED: 0,
	ISSUE_OPENED: 0,
	ISSUE_CLOSED: 0,
};

/** The fields a story spreads over weeks; the totals the server derives follow from them. */
type StoryCounts = Partial<Record<ActivityKind, number>> & { pullRequestsReviewed?: number };

/** A tally whose Contributions and comments add up the way the server's do. */
export function tallyOf(counts: StoryCounts): ActivityTally {
	const kinds = { ...KIND_ZERO, ...counts };
	const pullRequestsReviewed = counts.pullRequestsReviewed ?? 0;
	return {
		...kinds,
		pullRequestsReviewed,
		contributions: kinds.PULL_REQUEST_OPENED + pullRequestsReviewed + kinds.ISSUE_OPENED,
		comments: kinds.COMMENTED + kinds.CODE_COMMENTED,
	};
}

const SPREAD_FIELDS = [...ACTIVITY_KINDS, "pullRequestsReviewed"] as const;

/**
 * Ada's month, as skewed as a reviewer's month is: one issue, three merged, 12 pull requests reviewed
 * and 142 comments. Kinds of such different sizes are why no two share an axis.
 */
export const TALLY = tallyOf({
	PULL_REQUEST_OPENED: 4,
	PULL_REQUEST_MERGED: 3,
	PULL_REQUEST_CLOSED: 1,
	REVIEW_APPROVED: 11,
	REVIEW_CHANGES_REQUESTED: 3,
	REVIEW_COMMENTED: 4,
	COMMENTED: 60,
	CODE_COMMENTED: 82,
	ISSUE_OPENED: 1,
	pullRequestsReviewed: 12,
});

/**
 * Ada's month before this one: fewer merged, more pull requests reviewed, fewer comments — so each
 * tile says a different thing about the change.
 */
export const PREVIOUS_TALLY = tallyOf({
	PULL_REQUEST_OPENED: 3,
	PULL_REQUEST_MERGED: 1,
	REVIEW_APPROVED: 14,
	REVIEW_CHANGES_REQUESTED: 3,
	REVIEW_COMMENTED: 4,
	COMMENTED: 50,
	CODE_COMMENTED: 70,
	ISSUE_OPENED: 1,
	pullRequestsReviewed: 15,
});

type StoryPreset = Exclude<ActivityPreset, "all">;

/** The span a preset counts, ending at the story's clock, as the server reads it. */
export function spanOf(preset: StoryPreset): DateSpan {
	return {
		from: subDays(STORY_NOW, ACTIVITY_RANGE_DEFS[preset].days),
		to: new Date(STORY_NOW),
	};
}

/** A fixed, uneven rhythm — quiet weeks, a busy stretch — so the bars look like somebody's. */
const RHYTHM = [
	3, 5, 2, 6, 4, 0, 1, 7, 2, 5, 3, 8, 0, 0, 4, 6, 1, 3, 9, 2, 5, 0, 1, 4, 7, 3, 2, 6, 0, 5,
];

/**
 * Spreads each count over the weeks by the rhythm, shifted per field so no two peak together, and
 * makes the weeks add up to the total exactly, as the server's do.
 */
function spread(total: ActivityTally, count: number): ActivityTally[] {
	const weeks = Array.from({ length: count }, (): StoryCounts => ({}));
	for (const [shift, field] of SPREAD_FIELDS.entries()) {
		const weights = weeks.map((_, index) => RHYTHM[(index + shift * 3) % RHYTHM.length] ?? 1);
		const totalWeight = Math.max(
			1,
			weights.reduce((sum, weight) => sum + weight, 0),
		);
		const shares = weights.map((weight) => Math.floor((total[field] * weight) / totalWeight));
		let left = total[field] - shares.reduce((sum, share) => sum + share, 0);
		// The remainder goes to the heaviest weeks, one each, so a small count still lands somewhere.
		const heaviest = weights
			.map((weight, index) => ({ weight, index }))
			.sort((a, b) => b.weight - a.weight);
		for (let index = 0; left > 0; index = (index + 1) % heaviest.length) {
			const at = heaviest[index]?.index ?? 0;
			shares[at] = (shares[at] ?? 0) + 1;
			left -= 1;
		}
		for (const [index, week] of weeks.entries()) {
			week[field] = shares[index] ?? 0;
		}
	}
	return weeks.map(tallyOf);
}

const REPOSITORY_SPLIT = [0.7, 0.3];

function repositoriesOf(
	total: ActivityTally,
	repositories = REPOSITORIES,
): ActivityRepositoryCounts[] {
	return repositories.map((repository, index) => {
		const fraction = repositories.length === 1 ? 1 : (REPOSITORY_SPLIT[index] ?? 0);
		const share = (value: number) => Math.round(value * fraction);
		return {
			repository,
			counts: {
				contributions: share(total.contributions),
				pullRequestsOpened: share(total.PULL_REQUEST_OPENED),
				pullRequestsMerged: share(total.PULL_REQUEST_MERGED),
				pullRequestsReviewed: share(total.pullRequestsReviewed),
				peopleHelped: share(total.pullRequestsReviewed),
				issuesOpened: share(total.ISSUE_OPENED),
				comments: share(total.comments),
				activeWeeks: 1,
			},
			breakdown: {
				approvals: share(total.REVIEW_APPROVED),
				changeRequests: share(total.REVIEW_CHANGES_REQUESTED),
				commentReviews: share(total.REVIEW_COMMENTED),
				discussionComments: share(total.COMMENTED),
				codeComments: share(total.CODE_COMMENTED),
				issuesClosed: share(total.ISSUE_CLOSED),
				pullRequestsClosed: share(total.PULL_REQUEST_CLOSED),
			},
		};
	});
}

/** The chart examples place each kind on a UTC day inside its week, including partial weeks. */
function actionSeries(span: DateSpan, rows: ActivityOverview["weeks"]) {
	const days = new Map<number, ActivityAction[]>();
	const weeks = rows.flatMap(({ start, tally }) => {
		const actions = tallyActions(tally);
		const first = Math.max(span.from.getTime(), start.getTime());
		const end = Math.min(span.to.getTime(), start.getTime() + millisecondsInWeek);
		for (const [index, action] of actions.entries()) {
			const instant = first + Math.floor(((end - first) * (index + 0.5)) / actions.length);
			const day = Math.floor(instant / millisecondsInDay) * millisecondsInDay;
			const bucket = days.get(day) ?? [];
			bucket.push(action);
			days.set(day, bucket);
		}
		return actions.length > 0 ? [{ start, actions }] : [];
	});
	return {
		weeks,
		days: Array.from(days, ([start, actions]) => ({ start: new Date(start), actions })),
	};
}

/** An overview of `total` over a preset, one tally per week and adding up, for a presentational chart. */
export function overviewOf(total: ActivityTally, preset: StoryPreset): ActivityOverview {
	const span = spanOf(preset);
	const starts = weekStarts(span.from, span.to);
	const weeks = spread(total, starts.length).map((tally, index) => ({
		start: starts[index] ?? span.from,
		tally,
	}));
	return {
		userId: ada.id,
		tally: total,
		weeks,
		actionSeries: actionSeries(span, weeks),
		repositories: repositoriesOf(total),
	};
}

/**
 * An overview as the page receives it once it is in and current — with the period before it, when
 * the story sets a figure against one.
 */
export function readyOverview(
	overview: ActivityOverview,
	preset: StoryPreset = DEFAULT_ACTIVITY_PRESET,
	previous?: ActivityTally,
): ActivityOverviewState {
	return {
		status: "ready",
		overview,
		span: spanOf(preset),
		stale: false,
		previous: previous && { tally: previous, name: ACTIVITY_RANGE_DEFS[preset].previous },
	};
}

/**
 * A quiet month drawn week by week by hand, so its figures are known: one merge three weeks ago and
 * two last week, one approval, and nothing else.
 */
export const SPARSE_OVERVIEW: ActivityOverview = (() => {
	const span = spanOf("30d");
	const starts = weekStarts(span.from, span.to);
	const weeks = starts.map((start, index) => {
		const weeksAgo = starts.length - 1 - index;
		return {
			start,
			tally: tallyOf({
				PULL_REQUEST_MERGED: { 3: 1, 1: 2 }[weeksAgo] ?? 0,
				REVIEW_APPROVED: weeksAgo === 1 ? 1 : 0,
				pullRequestsReviewed: weeksAgo === 1 ? 1 : 0,
			}),
		};
	});
	return {
		userId: ada.id,
		tally: tallyOf({ PULL_REQUEST_MERGED: 3, REVIEW_APPROVED: 1, pullRequestsReviewed: 1 }),
		weeks,
		actionSeries: actionSeries(span, weeks),
		repositories: [],
	};
})();

export const OVERVIEW = overviewOf(TALLY, DEFAULT_ACTIVITY_PRESET);
export const GITLAB_OVERVIEW = {
	...OVERVIEW,
	repositories: repositoriesOf(TALLY, [
		{ id: pipelinesProject.id, key: "aet/pipelines", reference: pipelinesProject.reference },
	]),
};

/** The same activity over a month, for a component story that counts weeks one by one. */
export const MONTH_OVERVIEW = overviewOf(TALLY, "30d");

export const QUIET_OVERVIEW = overviewOf(tallyOf({}), "30d");

/** A year of activity, one tally per week. */
export const YEAR_OVERVIEW = overviewOf(
	tallyOf({
		PULL_REQUEST_OPENED: 48,
		PULL_REQUEST_MERGED: 41,
		PULL_REQUEST_CLOSED: 5,
		REVIEW_APPROVED: 132,
		REVIEW_CHANGES_REQUESTED: 29,
		REVIEW_COMMENTED: 51,
		COMMENTED: 704,
		CODE_COMMENTED: 988,
		ISSUE_OPENED: 12,
		ISSUE_CLOSED: 7,
		pullRequestsReviewed: 160,
	}),
	"1y",
);

// -- People ----------------------------------------------------------------------------------------

type StoryPerson = ActivityPerson & { storyWeeks: ActivityTally[] };

/** One row of the people table: its counts, and its weeks in the period, spread by the rhythm. */
function personOf(
	who: UserInfo,
	counts: StoryCounts & { peopleHelped?: number },
	options: Partial<Pick<ActivityPerson, "kind" | "firstContributionAt" | "lastWork">> = {},
): StoryPerson {
	const total = tallyOf(counts);
	const span = spanOf(DEFAULT_ACTIVITY_PRESET);
	const starts = weekStarts(span.from, span.to);
	const weeks = spread(total, starts.length);
	return {
		storyWeeks: weeks,
		person: who,
		kind: options.kind ?? "PERSON",
		firstContributionAt: options.firstContributionAt,
		lastWork: options.lastWork,
		counts: {
			contributions: total.contributions,
			pullRequestsOpened: total.PULL_REQUEST_OPENED,
			pullRequestsMerged: total.PULL_REQUEST_MERGED,
			pullRequestsReviewed: total.pullRequestsReviewed,
			peopleHelped: counts.peopleHelped ?? 0,
			issuesOpened: total.ISSUE_OPENED,
			comments: total.comments,
			activeWeeks: weeks.filter((week) => week.contributions > 0).length,
		},
		weeks: starts
			.map((start, index) => ({ start, contributions: weeks[index]?.contributions ?? 0 }))
			.filter((week) => week.contributions > 0),
	};
}

/**
 * A minute past local midnight `daysAgo` days before the story's clock, so a row falls on the day
 * it is meant to whatever time of day the story runs.
 */
const onDay = (daysAgo: number, minutes = 0): Date =>
	addMinutes(subDays(startOfDay(STORY_NOW), daysAgo), 1 + minutes);

/**
 * When the work of the workspace moved. The timeline and the last work of each person come from the
 * same activity, so nobody's last work is newer than the row of that work.
 */
const RETRY_MOVED = minutesBefore(10);
const REVIEW_DECISION_MOVED = onDay(1, 960);
const RESTORE_DRILL_MOVED = onDay(1, 240);

/** The work a person touched last, as the people read names it. */
export function lastWorkOn(item: WorkItem, occurredAt: Date): ActivityLastWork {
	const { type, reference, state, isDraft, repository } = item;
	if (
		!repository ||
		!isVisibleReference(repository.reference) ||
		repository.reference.path === undefined
	) {
		throw new Error("Missing story repository");
	}
	return {
		occurredAt,
		work: {
			type,
			reference,
			state,
			isDraft,
			repository: {
				id: repository.id,
				key: repository.reference.path,
				reference: repository.reference,
			},
		},
	};
}

/**
 * A small team in name order. Bob worked last, Bob and Dana tie on Contributions, and Ada has the
 * most of them. What Dana worked on last is gone from the provider.
 */
export const PEOPLE: StoryPerson[] = [
	personOf(
		ada,
		{ ...TALLY, peopleHelped: 9 },
		{ lastWork: lastWorkOn(mergedPullRequest, REVIEW_DECISION_MOVED) },
	),
	personOf(
		bob,
		{
			PULL_REQUEST_OPENED: 5,
			PULL_REQUEST_MERGED: 4,
			REVIEW_APPROVED: 9,
			REVIEW_CHANGES_REQUESTED: 1,
			COMMENTED: 3,
			CODE_COMMENTED: 16,
			pullRequestsReviewed: 7,
			ISSUE_OPENED: 1,
			peopleHelped: 4,
		},
		{ lastWork: lastWorkOn(changesRequestedPullRequest, RETRY_MOVED) },
	),
	personOf(
		chen,
		{
			pullRequestsReviewed: 2,
			REVIEW_APPROVED: 2,
			peopleHelped: 2,
			COMMENTED: 1,
			CODE_COMMENTED: 7,
			PULL_REQUEST_MERGED: 1,
		},
		{ lastWork: lastWorkOn(assignedIssue, RESTORE_DRILL_MOVED) },
	),
	personOf(
		dana,
		{
			PULL_REQUEST_OPENED: 6,
			PULL_REQUEST_MERGED: 5,
			pullRequestsReviewed: 6,
			REVIEW_APPROVED: 6,
			COMMENTED: 1,
			CODE_COMMENTED: 10,
			ISSUE_OPENED: 1,
			peopleHelped: 3,
		},
		{ lastWork: { occurredAt: daysBefore(4) } },
	),
	personOf(
		elodie,
		{ PULL_REQUEST_OPENED: 1, PULL_REQUEST_MERGED: 1 },
		{ firstContributionAt: daysBefore(6), lastWork: lastWorkOn(draftPullRequest, daysBefore(5)) },
	),
];

export const AUTOMATION: ActivityPerson[] = [
	personOf(
		user(90, "dependabot[bot]", "dependabot[bot]"),
		{ PULL_REQUEST_OPENED: 14 },
		{
			kind: "BOT",
		},
	),
	personOf(
		user(91, "release-robot", "Release Robot"),
		{ PULL_REQUEST_OPENED: 4 },
		{
			kind: "AUTOMATION",
		},
	),
];

const storyCoverage = { since: daysBefore(400), completeRepositories: 2, totalRepositories: 2 };

/**
 * The response the people table reads, for `people` in the last 90 days. Élodie's first contribution
 * is in it, unless `firstContributors` says whose is.
 */
export function peopleOf(
	people: StoryPerson[],
	options: { automation?: ActivityPerson[]; firstContributors?: readonly number[] } = {},
): ActivityPeople {
	const span = spanOf(DEFAULT_ACTIVITY_PRESET);
	const weeks = weekStarts(span.from, span.to).map((start) => ({ start, tally: tallyOf({}) }));
	const members = people.map(({ storyWeeks, ...person }) => {
		for (const [index, week] of weeks.entries()) {
			for (const kind of ACTIVITY_KINDS) {
				week.tally[kind] += storyWeeks[index]?.[kind] ?? 0;
			}
		}
		return person;
	});
	return {
		...span,
		actionSeries: actionSeries(span, weeks),
		people: members,
		automation: options.automation ?? [],
		coverage: storyCoverage,
		highlights: {
			firstContributors: [...(options.firstContributors ?? [elodie.id])].filter((id) =>
				people.some(({ person }) => person.id === id),
			),
		},
		repositories: REPOSITORIES,
		teams: TEAMS,
	};
}

export function readyPeople(people: ActivityPeople): ActivityPeopleState {
	return { status: "ready", people, stale: false };
}

/**
 * What the public page reads for `people`: the same figures, keyed by login in the public highlights,
 * and only the public repositories.
 */
export function publicActivityOf(
	people: ActivityPerson[],
	overrides: Partial<PublicActivity> = {},
): PublicActivity {
	return {
		workspaceName: "Hephaestus",
		allowSearchEngines: false,
		...spanOf(DEFAULT_ACTIVITY_PRESET),
		coverage: storyCoverage,
		repositories: REPOSITORIES.map(({ key, reference }) => ({ key, reference })),
		highlights: {
			firstContributors: people
				.filter(({ person }) => person.id === elodie.id)
				.map(({ person }) => person.login),
		},
		people: people.map(({ person, counts, firstContributionAt, weeks }) => ({
			login: person.login,
			reference: person.reference,
			counts,
			firstContributionAt,
			weeks,
		})),
		...overrides,
	};
}

export function readyPublicPeople(activity: PublicActivity): PeopleTableState {
	return { status: "ready", people: publicPeopleRows(activity), stale: false };
}

const FIRST_NAMES = [
	"Amara",
	"Bruno",
	"Carla",
	"Dmitri",
	"Esme",
	"Farid",
	"Greta",
	"Hugo",
	"Ines",
	"Jonas",
	"Kaito",
	"Lena",
	"Mateo",
	"Nadia",
	"Omar",
	"Priya",
	"Quentin",
	"Rosa",
	"Sven",
	"Tara",
	"Umar",
	"Vera",
	"Wim",
	"Xenia",
	"Yusuf",
	"Zoe",
];

const LAST_NAMES = [
	"Achebe",
	"Berg",
	"Castro",
	"Dubois",
	"Eriksen",
	"Fischer",
	"Gallo",
	"Horvat",
	"Ito",
	"Jansen",
];

const LAST_ITEMS = [
	mergedPullRequest,
	assignedIssue,
	changesRequestedPullRequest,
	draftPullRequest,
];

/**
 * A workspace of 250 contributors: many with one or two pieces of work, some who only review, a
 * few who do a bit of everything — the shape a large course or open-source workspace has.
 */
export const LARGE_PEOPLE: StoryPerson[] = Array.from({ length: 250 }, (_, index) => {
	const first = FIRST_NAMES[index % FIRST_NAMES.length] ?? "Sam";
	const last = LAST_NAMES[Math.floor(index / FIRST_NAMES.length) % LAST_NAMES.length] ?? "Lee";
	const who = user(1000 + index, `${first}-${last}-${index}`.toLowerCase(), `${first} ${last}`);
	const seed = RHYTHM[index % RHYTHM.length] ?? 0;
	const lastWork = lastWorkOn(
		LAST_ITEMS[index % LAST_ITEMS.length] ?? mergedPullRequest,
		hoursBefore(index + 1),
	);
	if (index % 10 === 7) {
		return personOf(
			who,
			{ pullRequestsReviewed: seed + 1, REVIEW_APPROVED: seed + 2, peopleHelped: 1 },
			{ lastWork },
		);
	}
	if (index % 17 === 0) {
		return personOf(
			who,
			{
				PULL_REQUEST_OPENED: 1 + (seed % 3),
				PULL_REQUEST_MERGED: seed % 3,
				pullRequestsReviewed: seed,
				REVIEW_APPROVED: seed,
				ISSUE_OPENED: seed % 2,
				peopleHelped: Math.min(seed, 4),
			},
			{ lastWork },
		);
	}
	return personOf(who, { ISSUE_OPENED: 1 + (index % 2) }, { lastWork });
});

// -- Timeline --------------------------------------------------------------------------------------

function event(kind: ActivityKind, credited: UserInfo, occurredAt: Date) {
	return { kind, credited, occurredAt };
}

function codeComments(credited: UserInfo, start: Date, count: number) {
	return Array.from({ length: count }, (_, index) =>
		event("CODE_COMMENTED", credited, addMinutes(start, index)),
	);
}

/** The server counts the entire history but sends only the twenty most recent dates. */
function work(
	item: WorkItem | undefined,
	facts: ReturnType<typeof event>[],
	eventId = "1",
): ActivityWork {
	const latest = facts.at(-1);
	if (!latest) {
		throw new Error("A story work item needs an event");
	}
	const tally = tallyOf({});
	const people = new Map<number, UserInfo>();
	for (const { kind, credited } of facts) {
		tally[kind] += 1;
		people.set(credited.id, credited);
	}
	return {
		id: item ? `work:${item.id}` : `event:${eventId}`,
		work: item,
		actions: tallyActions(tally),
		lastOccurredAt: latest.occurredAt,
		people: [...people.values()],
		hasLinkedWork: false,
		occurrences: facts
			.slice(-20)
			.reverse()
			.map(({ kind, credited, occurredAt }) => ({ kind, actorId: credited.id, occurredAt })),
	};
}

const chensPullRequest = pullRequest(113, 2287, "Group the timeline by the work it happened on", {
	author: chen,
	state: "MERGED",
	createdAt: daysBefore(8),
});

export const WORK_LOG: ActivityWork[] = [
	work(reviewRequest, [
		...codeComments(ada, minutesBefore(55), 4),
		event("REVIEW_COMMENTED", ada, earlierToday(40)),
	]),
	work(mergedPullRequest, [
		event("COMMENTED", ada, onDay(2, 930)),
		event("COMMENTED", ada, onDay(1, 900)),
		event("PULL_REQUEST_MERGED", ada, REVIEW_DECISION_MOVED),
	]),
	work(changesRequestedPullRequest, [
		event("PULL_REQUEST_OPENED", ada, daysBefore(3)),
		event("COMMENTED", ada, onDay(2, 800)),
		event("COMMENTED", ada, onDay(1, 510)),
		event("COMMENTED", ada, onDay(1, 600)),
	]),
	work(chensPullRequest, [
		...codeComments(ada, onDay(3, 540), 24),
		event("REVIEW_CHANGES_REQUESTED", ada, onDay(3, 575)),
		...codeComments(ada, onDay(2, 780), 16),
		event("REVIEW_APPROVED", ada, onDay(2, 840)),
	]),
	work(
		issue(117, 1390, "Add a restore test for encrypted backups", {
			author: ada,
			createdAt: onDay(4, 40),
		}),
		[event("ISSUE_OPENED", ada, onDay(4, 40)), event("COMMENTED", ada, onDay(4, 60))],
	),
	work(undefined, [event("PULL_REQUEST_CLOSED", ada, onDay(5))], "5f0c"),
];

/** Merge credit goes to the author. The event does not say who pressed Merge. */
export const WORKSPACE_WORK_LOG: ActivityWork[] = [
	work(changesRequestedPullRequest, [
		...codeComments(chen, onDay(2, 600), 3),
		event("REVIEW_APPROVED", chen, onDay(2, 610)),
		...codeComments(bob, minutesBefore(50), 6),
		event("REVIEW_CHANGES_REQUESTED", bob, RETRY_MOVED),
	]),
	work(reviewRequest, [
		event("PULL_REQUEST_OPENED", bob, daysBefore(3)),
		event("COMMENTED", bob, onDay(1, 600)),
		event("COMMENTED", bob, hoursBefore(3)),
		event("COMMENTED", bob, minutesBefore(70)),
	]),
	work(mergedPullRequest, [event("PULL_REQUEST_MERGED", ada, REVIEW_DECISION_MOVED)]),
	work(assignedIssue, [
		event("COMMENTED", dana, onDay(5, 840)),
		event("COMMENTED", chen, RESTORE_DRILL_MOVED),
	]),
	work(chensPullRequest, [
		...codeComments(ada, onDay(5, 600), 10),
		...codeComments(bob, onDay(5, 660), 10),
		...codeComments(chen, onDay(5, 720), 4),
		...codeComments(dana, onDay(5, 780), 10),
		...codeComments(eli, onDay(4, 600), 3),
		...codeComments(fay, onDay(4, 660), 3),
		event("REVIEW_APPROVED", bob, onDay(2, 800)),
		event("REVIEW_APPROVED", ada, onDay(2, 840)),
		event("PULL_REQUEST_MERGED", chen, onDay(2, 980)),
	]),
];

export const LONG_WORK_LOG: ActivityWork[] = [
	work(longTitlePullRequest, [
		...codeComments(ada, hoursBefore(26), 1000),
		event("REVIEW_COMMENTED", ada, earlierToday(10)),
	]),
	...WORK_LOG.slice(1, 3),
];

export const GITLAB_WORK_LOG: ActivityWork[] = WORK_LOG.map((item) => ({
	...item,
	work: item.work && onGitLab(item.work),
	people: item.people.map(gitLabUser),
}));
