import type {
	ActivityBreakdown,
	ActivityCounts,
	ActivityFacets,
	ActivityKind,
	ActivityPeople,
	ActivityPersonDetail,
	ActivityWork,
	RepositoryInfo,
	TeamInfo,
	UserInfo,
	WorkspacePerson,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { daysAgo, story } from "#screenshot-story";

const { alex: alexStory, theo, mina, jonas, priya, sam, lea } = story.people;
const members = { alex: alexStory, theo, mina, jonas, priya, sam, lea };

export const orbitPeople = Object.entries(members).map(([key, person]): WorkspacePerson => ({
	id: String(person.id),
	name: person.name,
	login: person.login,
	profileUrl: `https://github.com/${person.login}`,
	workAuthorId: person.id,
	formerMember: false,
	teams: story.teams
		.filter((team) => team.people.some((member) => member === key))
		.map(({ id, name }) => ({ id, name })),
}));

const repositories = story.repositories.map((nameWithOwner, index): RepositoryInfo => ({
	id: index + 1,
	name: nameWithOwner.slice(nameWithOwner.indexOf("/") + 1),
	nameWithOwner,
	htmlUrl: `https://github.com/${nameWithOwner}`,
	hiddenFromContributions: false,
}));

export const orbitTeams = story.teams.map((team, index): TeamInfo => ({
	id: team.id,
	name: team.name,
	slug: team.name.toLowerCase(),
	hidden: false,
	privacy: "VISIBLE",
	organization: "orbit-labs",
	labels: [],
	members: team.people.map((key) => ({
		...members[key],
		avatarUrl: "",
		htmlUrl: `https://github.com/${members[key].login}`,
	})),
	membershipCount: team.people.length,
	repoPermissionCount: 1,
	repositories: repositories.slice(index, index + 1),
}));

type PersonKey = keyof typeof members;

export function personForWork(key: PersonKey): UserInfo {
	return providerPerson(members[key]);
}

function providerPerson(person: (typeof members)[PersonKey]): UserInfo {
	return { ...person, avatarUrl: "", htmlUrl: `https://github.com/${person.login}` };
}

export function personById(id: number) {
	const person = Object.values(members).find((candidate) => candidate.id === id);
	return person && providerPerson(person);
}

function workRow(
	number: number,
	title: string,
	person: PersonKey,
	repositoryIndex: number,
	days: number,
	kinds: readonly ActivityKind[],
	state: "OPEN" | "MERGED" | "CLOSED" = "OPEN",
): Wire<ActivityWork> {
	const repository = repositories[repositoryIndex];
	const issue = kinds.includes("ISSUE_OPENED");
	const type = issue ? "ISSUE" : "PULL_REQUEST";
	const author = personForWork(person);
	return {
		id: `work:${number}`,
		work: {
			id: number,
			number,
			title,
			author,
			htmlUrl: repository && `${repository.htmlUrl}/${issue ? "issues" : "pull"}/${number}`,
			type,
			state,
			isDraft: false,
			repository,
			createdAt: daysAgo(days + 1),
			updatedAt: daysAgo(days),
		},
		lastOccurredAt: daysAgo(days),
		people: [author],
		actions: kinds.map((kind) => ({ kind, count: 1 })),
	};
}

const opened = "PULL_REQUEST_OPENED";
const merged = "PULL_REQUEST_MERGED";
const approved = "REVIEW_APPROVED";
const issue = "ISSUE_OPENED";
const comment = "COMMENTED";
const alexWork = Object.values(story.work).map((item, index) =>
	workRow(
		Number(item.label.slice(1)),
		item.title ?? item.label,
		"alex",
		index === 1 ? 1 : 0,
		[18, 8, 3, 1][index] ?? 1,
		index < 2 ? [opened, merged] : [opened],
		index < 2 ? "MERGED" : "OPEN",
	),
);

const samplingFix = workRow(
	231,
	"Keep sampling stable when a worker restarts",
	"mina",
	0,
	4,
	[opened, merged],
	"MERGED",
);
const dashboardFix = workRow(
	246,
	"Keep the chart scale when the window changes",
	"priya",
	1,
	7,
	[opened, merged],
	"MERGED",
);
const reviewedByAlex = (row: Wire<ActivityWork>): Wire<ActivityWork> => ({
	...row,
	people: [personForWork("alex")],
	actions: [
		{ kind: approved, count: 1 },
		{ kind: comment, count: 1 },
	],
});

export const workByPerson = {
	alex: [
		...alexWork,
		reviewedByAlex(samplingFix),
		reviewedByAlex(dashboardFix),
		workRow(238, "Track jobs that retry without a delay", "alex", 0, 5, [issue, comment]),
		workRow(172, "Record how long the client waits", "alex", 0, 110, [opened, merged], "MERGED"),
	],
	theo: [],
	mina: [
		samplingFix,
		workRow(234, "Group ingest errors by their cause", "mina", 0, 2, [opened, comment]),
	],
	jonas: [
		workRow(241, "Record queue time before a retry", "jonas", 0, 8, [opened, merged], "MERGED"),
	],
	priya: [dashboardFix],
	sam: [workRow(251, "Add a label to the active range", "sam", 1, 3, [opened])],
	lea: [workRow(257, "Show which tenant has an empty dashboard", "lea", 1, 6, [issue, comment])],
} satisfies Record<PersonKey, Wire<ActivityWork>[]>;

const newestFirst = (a: Wire<ActivityWork>, b: Wire<ActivityWork>) =>
	b.lastOccurredAt.localeCompare(a.lastOccurredAt);

export const orbitWork = [...alexWork].sort(newestFirst);
export const noWork = { content: [], hasMore: false };

export function personWork(accountId: number) {
	return Object.values(workByPerson)
		.flat()
		.filter(({ people }) => people.some(({ id }) => id === accountId))
		.sort(newestFirst);
}

export function workspaceWork() {
	const byWork = new Map<string, Wire<ActivityWork>>();
	for (const rows of Object.values(workByPerson)) {
		for (const row of rows) {
			const prior = byWork.get(row.id);
			byWork.set(
				row.id,
				prior === undefined
					? row
					: {
							...row,
							people: [...prior.people, ...row.people],
							actions: [...prior.actions, ...row.actions],
						},
			);
		}
	}
	return [...byWork.values()].sort(newestFirst);
}

const storyPeriod = { from: daysAgo(30), to: daysAgo(0) };
export const alex = personForWork("alex");

function metrics(rows: readonly Wire<ActivityWork>[]) {
	const total = (kind: ActivityKind) =>
		rows
			.flatMap(({ actions }) => actions)
			.reduce((count, action) => count + (action.kind === kind ? action.count : 0), 0);
	const pullRequestsOpened = total(opened);
	const pullRequestsReviewed =
		total(approved) + total("REVIEW_CHANGES_REQUESTED") + total("REVIEW_COMMENTED");
	const issuesOpened = total(issue);
	return {
		counts: {
			contributions: pullRequestsOpened + pullRequestsReviewed + issuesOpened,
			pullRequestsOpened,
			pullRequestsMerged: total(merged),
			pullRequestsReviewed,
			issuesOpened,
			peopleHelped: pullRequestsReviewed,
			comments: total(comment) + total("CODE_COMMENTED"),
			activeWeeks: new Set(rows.map(({ lastOccurredAt }) => weekOf(lastOccurredAt))).size,
		} satisfies ActivityCounts,
		breakdown: {
			approvals: total(approved),
			changeRequests: total("REVIEW_CHANGES_REQUESTED"),
			codeComments: total("CODE_COMMENTED"),
			commentReviews: total("REVIEW_COMMENTED"),
			discussionComments: total(comment),
			issuesClosed: total("ISSUE_CLOSED"),
			pullRequestsClosed: total("PULL_REQUEST_CLOSED"),
		} satisfies ActivityBreakdown,
	};
}

function weekOf(at: string): string {
	const date = new Date(at);
	date.setUTCDate(date.getUTCDate() - ((date.getUTCDay() + 6) % 7));
	date.setUTCHours(0, 0, 0, 0);
	return date.toISOString();
}

function weeks(rows: readonly Wire<ActivityWork>[]) {
	const grouped = new Map<string, Wire<ActivityWork>[]>();
	for (const row of rows) {
		const start = weekOf(row.lastOccurredAt);
		const week = grouped.get(start) ?? [];
		week.push(row);
		grouped.set(start, week);
	}
	return [...grouped]
		.map(([start, week]) => ({ start, ...metrics(week) }))
		.sort((a, b) => a.start.localeCompare(b.start));
}

export const facets: Wire<ActivityFacets> = {
	repositories: repositories.map((repo) => ({
		id: repo.id,
		key: repo.nameWithOwner,
		name: repo.name,
	})),
	teams: orbitTeams.map(({ id, slug, name }) => ({ id, key: slug, name })),
};

export function workspaceActivity(
	include: (row: Wire<ActivityWork>, person: UserInfo) => boolean,
	span = storyPeriod,
): Wire<ActivityPeople> {
	const people = Object.values(workByPerson).flatMap((theirWork) => {
		const person = theirWork[0]?.people[0];
		if (person === undefined) {
			return [];
		}
		const rows = theirWork.filter((row) => include(row, person)).sort(newestFirst);
		const last = rows[0];
		const repository = facets.repositories.find(({ id }) => id === last?.work?.repository?.id);
		if (!last || !last.work || !repository) {
			return [];
		}
		return [
			{
				person,
				kind: "PERSON" as const,
				counts: metrics(rows).counts,
				weeks: weeks(rows).map(({ start, counts }) => ({
					start,
					contributions: counts.contributions,
				})),
				lastWork: { occurredAt: last.lastOccurredAt, work: { ...last.work, repository } },
			},
		];
	});
	return {
		...facets,
		...span,
		people,
		automation: [],
		coverage: { totalRepositories: 2, completeRepositories: 2, since: daysAgo(180) },
		highlights: { firstContributors: [] },
	};
}

export function ownActivity(
	person: UserInfo,
	rows: Wire<ActivityWork>[],
	span = storyPeriod,
): Wire<ActivityPersonDetail> {
	return {
		...span,
		person,
		kind: "PERSON",
		...metrics(rows),
		weeks: weeks(rows),
		repositories: facets.repositories.flatMap((repository) => {
			const inRepository = rows.filter(({ work }) => work?.repository?.id === repository.id);
			return inRepository.length === 0 ? [] : [{ repository, ...metrics(inRepository) }];
		}),
	};
}
