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

import { daysAgo, orbitCourse, story } from "#screenshot-story";

type CoursePerson = (typeof orbitCourse.people)[number];

export const orbitPeople = orbitCourse.people.map((person): WorkspacePerson => ({
	id: String(person.id),
	name: person.name,
	login: person.login,
	profileUrl: `https://github.com/${person.login}`,
	workAuthorId: person.id,
	formerMember: false,
	teams: orbitCourse.teams
		.filter((team) => team.people.some((member) => member.id === person.id))
		.map(({ id, name }) => ({ id, name })),
}));

const repositories = story.repositories.map((nameWithOwner, index): RepositoryInfo => ({
	id: index + 1,
	name: nameWithOwner.slice(nameWithOwner.indexOf("/") + 1),
	nameWithOwner,
	htmlUrl: `https://github.com/${nameWithOwner}`,
	hiddenFromContributions: false,
}));

export const orbitTeams = orbitCourse.teams.map((team, index): TeamInfo => ({
	id: team.id,
	name: team.name,
	slug: team.name.toLowerCase(),
	hidden: false,
	privacy: "VISIBLE",
	organization: "orbit-labs",
	labels: [],
	members: team.people.map(providerPerson),
	membershipCount: team.people.length,
	repoPermissionCount: 1,
	repositories: repositories.filter((_repo, position) => position === index % repositories.length),
}));

type PersonKey = Exclude<keyof typeof story.people, "ines">;

export function personForWork(key: PersonKey): UserInfo {
	return providerPerson(story.people[key]);
}

function providerPerson(person: CoursePerson): UserInfo {
	return { ...person, avatarUrl: "", htmlUrl: `https://github.com/${person.login}` };
}

export function personById(id: number) {
	const person = orbitCourse.people.find((candidate) => candidate.id === id);
	return person && providerPerson(person);
}

function workRow(
	number: number,
	title: string,
	person: CoursePerson,
	repositoryIndex: number,
	days: number,
	kinds: readonly ActivityKind[],
	state: "OPEN" | "MERGED" | "CLOSED" = "OPEN",
): Wire<ActivityWork> {
	const repository = repositories[repositoryIndex];
	const issue = kinds.includes("ISSUE_OPENED");
	const type = issue ? "ISSUE" : "PULL_REQUEST";
	const author = providerPerson(person);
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
const workDays = [18, 8, 3, 1, 4, 8, 3, 5, 14, 7, 2, 6];
const courseWork = orbitCourse.work.map(({ item, person }, index) => {
	const isMerged = [0, 1, 4, 5, 9].includes(index);
	return workRow(
		Number(item.label.slice(1)),
		item.title ?? item.label,
		person,
		repositories.findIndex(({ nameWithOwner }) => nameWithOwner === item.container),
		workDays[index] ?? 1,
		isMerged ? [opened, merged] : [opened],
		isMerged ? "MERGED" : "OPEN",
	);
});

const reviewedBy = (row: Wire<ActivityWork>, reviewer: PersonKey): Wire<ActivityWork> => ({
	...row,
	people: [personForWork(reviewer)],
	actions: [
		{ kind: approved, count: 1 },
		{ kind: comment, count: 1 },
	],
});

const sourceWork = [
	...courseWork,
	...courseWork.flatMap((row) => {
		switch (row.work?.number ?? 0) {
			case 231:
			case 241: {
				return [reviewedBy(row, "alex")];
			}
			case 214: {
				return [reviewedBy(row, "mina"), reviewedBy(row, "jonas")];
			}
			case 219: {
				return [reviewedBy(row, "priya")];
			}
			default: {
				return [];
			}
		}
	}),
	workRow(257, "Show which tenant has an empty dashboard", story.people.lea, 1, 6, [
		issue,
		comment,
	]),
	workRow(259, "Track jobs that retry without a delay", story.people.alex, 0, 5, [issue, comment]),
	workRow(
		172,
		"Record how long the client waits",
		story.people.alex,
		0,
		110,
		[opened, merged],
		"MERGED",
	),
];

const newestFirst = (a: Wire<ActivityWork>, b: Wire<ActivityWork>) =>
	b.lastOccurredAt.localeCompare(a.lastOccurredAt);

export const orbitWork = courseWork
	.filter(({ work }) => work?.author?.id === story.people.alex.id)
	.sort(newestFirst);
export const noWork = { content: [], hasMore: false };

export function personWork(accountId: number) {
	return sourceWork
		.filter(({ people }) => people.some(({ id }) => id === accountId))
		.sort(newestFirst);
}

export function workspaceWork() {
	const byWork = new Map<string, Wire<ActivityWork>>();
	for (const row of sourceWork) {
		const prior = byWork.get(row.id);
		const actions = new Map(prior?.actions.map(({ kind, count }) => [kind, count]));
		for (const { kind, count } of row.actions) {
			actions.set(kind, (actions.get(kind) ?? 0) + count);
		}
		byWork.set(
			row.id,
			prior === undefined
				? row
				: {
						...row,
						people: [...prior.people, ...row.people],
						actions: [...actions].map(([kind, count]) => ({ kind, count })),
					},
		);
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
	const people = orbitCourse.people.flatMap((identity) => {
		const person = providerPerson(identity);
		const rows = personWork(person.id).filter((row) => include(row, person));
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
