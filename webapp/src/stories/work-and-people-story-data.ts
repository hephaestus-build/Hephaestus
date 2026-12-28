import type {
	ActivityBreakdown,
	ActivityCounts,
	ActivityFacets,
	ActivityKind,
	ActivityPeople,
	ActivityPersonDetail,
	ActivitySummary,
	ActivityWork,
	ActivityWorkEvent,
	RepositoryInfo,
	TeamInfo,
	UserInfo,
	WorkspacePerson,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ITEM_KIND } from "@/lib/item-kinds";

import { daysAgo, orbitCourse, story } from "#screenshot-story";

type CoursePerson = (typeof orbitCourse.people)[number];

export const orbitPeople = orbitCourse.people.map((person, index): WorkspacePerson => ({
	id: String(person.id),
	name: person.name,
	login: person.login,
	profileUrl: `https://github.com/${person.login}`,
	workAuthorId: person.id,
	formerMember: false,
	work:
		index < 3
			? {
					open: [
						{
							type: "PULL_REQUEST",
							repository: "orbit-labs/telemetry-service",
							number: 226 + index,
							title:
								[
									"Expire cached tenant lookups",
									"Recover the cursor after a timeout",
									"Set a limit for the ingest queue",
								][index] ?? "Set a limit for the ingest queue",
							htmlUrl: `https://github.com/orbit-labs/telemetry-service/pull/${226 + index}`,
							openedAt: new Date(daysAgo([2, 3, 15][index] ?? 15)),
							draft: false,
							reviewDecision: index === 0 ? "CHANGES_REQUESTED" : "REVIEW_REQUIRED",
							reviewers:
								index === 2
									? []
									: [
											{
												state: index === 0 ? "CHANGES_REQUESTED" : "REQUESTED",
												user: providerPerson(index === 0 ? story.people.mina : story.people.alex),
											},
										],
						},
					],
					hasMore: false,
				}
			: { open: [], hasMore: false },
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
	id = number,
): Wire<ActivityWork> {
	const repository = repositories[repositoryIndex];
	const issue = kinds.includes("ISSUE_OPENED");
	const type = issue ? "ISSUE" : "PULL_REQUEST";
	const author = providerPerson(person);
	return {
		id: `work:${id}`,
		work: {
			id,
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
const courseWork = orbitCourse.work
	.filter(({ item }) => item.kind === ITEM_KIND.pullRequest)
	.map(({ item, person }, index) => {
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

const courseIssues = orbitCourse.work
	.filter(({ item }) => item.kind === ITEM_KIND.issue)
	.map(({ item, person }, index) =>
		workRow(
			Number(item.label.slice(1)),
			item.title ?? item.label,
			person,
			repositories.findIndex(({ nameWithOwner }) => nameWithOwner === item.container),
			4 + index,
			[issue, comment],
		),
	);

const reviewedBy = (row: Wire<ActivityWork>, reviewer: CoursePerson): Wire<ActivityWork> => ({
	...row,
	people: [providerPerson(reviewer)],
	actions: [
		{ kind: approved, count: 1 },
		{ kind: comment, count: 1 },
	],
});

const changeSubjects = [
	"Reduce retries after reconnecting",
	"Keep the last successful response",
	"Handle requests that arrive together",
	"Show the last successful refresh",
	"Preserve filters after reopening the page",
	"Keep delayed samples in the correct order",
	"Explain expired data in the status message",
	"Add a test for interrupted requests",
];
const issueSubjects = [
	"Check the result when a service restarts",
	"Record an example with missing timestamps",
	"Reproduce the delay after reconnecting",
	"Check why some records stay in the queue",
	"Describe what happens when the source is empty",
	"Confirm when a retry becomes visible",
];

/** Use the course's teams and repositories for the work leading up to its shared pull requests. */
function courseHistory(): Wire<ActivityWork>[] {
	const history: Wire<ActivityWork>[] = [];
	const current = [0, 0, 0, 13, 19, 9, 17, 5, 23, 12, 14, 8, 4];
	const previous = [10, 4, 17, 12, 21, 6, 12, 19, 10, 8, 16, 5, 7];
	const nextChangeNumber = repositories.map(() => 200);
	for (const [week, changes] of [...current, ...previous].entries()) {
		for (const [index, person] of orbitCourse.people.entries()) {
			const teamIndex = orbitCourse.teams.findIndex((team) =>
				team.people.some(({ id }) => id === person.id),
			);
			const repo = (teamIndex === -1 ? week : teamIndex) % repositories.length;
			const day = week * 7 + ((index * 2 + week) % 5) + 1;
			const sequence = week * orbitCourse.people.length + index;
			const spot = (index * 11 + week * 7) % orbitCourse.people.length;
			if (spot < Math.floor(changes / 2) + (week % 4) + 2) {
				history.push(
					workRow(
						1000 + sequence,
						issueSubjects[(index + week) % issueSubjects.length] ?? "Check source history",
						person,
						repo,
						day,
						[issue, comment, "ISSUE_CLOSED"],
						"CLOSED",
					),
				);
			}
			if (spot >= changes) {
				continue;
			}
			const number = nextChangeNumber[repo] ?? 200;
			nextChangeNumber[repo] = number - 1;
			const work = workRow(
				number,
				changeSubjects[(index + week) % changeSubjects.length] ?? "Check recorded work",
				person,
				repo,
				day,
				spot % 7 === 0 ? [opened, "PULL_REQUEST_CLOSED"] : [opened, merged],
				spot % 7 === 0 ? "CLOSED" : "MERGED",
				2000 + sequence,
			);
			const peers = orbitCourse.teams[teamIndex]?.people ?? orbitCourse.people;
			const reviewer = peers
				.filter(({ id }) => id !== person.id)
				.at((index + week) % (peers.length - 1));
			history.push(work);
			if (reviewer !== undefined && spot % 9 !== 0) {
				const reviewed = reviewedBy(work, reviewer);
				history.push({
					...reviewed,
					actions:
						spot % 5 === 0 ? [{ kind: "REVIEW_CHANGES_REQUESTED", count: 1 }] : reviewed.actions,
				});
			}
		}
	}
	return history;
}

const sourceWork = [
	...courseWork,
	...courseIssues,
	...courseWork.flatMap((row) => {
		switch (row.work?.number ?? 0) {
			case 231:
			case 241: {
				return [reviewedBy(row, story.people.alex)];
			}
			case 214: {
				return [reviewedBy(row, story.people.mina), reviewedBy(row, story.people.jonas)];
			}
			case 219: {
				return [reviewedBy(row, story.people.priya)];
			}
			default: {
				return [];
			}
		}
	}),
	...courseHistory(),
	workRow(257, "Show which tenant has an empty dashboard", story.people.lea, 1, 6, [
		issue,
		comment,
	]),
	workRow(259, "Track jobs that retry without a delay", story.people.alex, 0, 5, [issue, comment]),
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

type WorkScope = (row: Wire<ActivityWork>, person: UserInfo) => boolean;

export function workspaceWork(include?: WorkScope) {
	const byWork = new Map<string, Wire<ActivityWork>>();
	for (const row of sourceWork) {
		if (include !== undefined && !row.people.some((person) => include(row, person))) {
			continue;
		}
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
	const reviewed = rows.filter(({ actions }) =>
		actions.some(
			({ kind }) =>
				kind === approved || kind === "REVIEW_CHANGES_REQUESTED" || kind === "REVIEW_COMMENTED",
		),
	);
	const pullRequestsReviewed = new Set(reviewed.map(({ id }) => id)).size;
	const issuesOpened = total(issue);
	return {
		counts: {
			contributions: pullRequestsOpened + pullRequestsReviewed + issuesOpened,
			pullRequestsOpened,
			pullRequestsMerged: total(merged),
			pullRequestsReviewed,
			issuesOpened,
			peopleHelped: new Set(reviewed.flatMap(({ work }) => (work?.author ? [work.author.id] : [])))
				.size,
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

const coverage = {
	totalRepositories: repositories.length,
	completeRepositories: repositories.length,
	since: daysAgo(180),
};

export function workspaceSummary(
	include: WorkScope,
	span: typeof storyPeriod,
): Wire<ActivitySummary> {
	const content = workspaceWork(include);
	const actors = new Set(content.flatMap(({ people }) => people.map(({ id }) => id)));
	return {
		...span,
		coverage,
		comparisonAvailable: span.from >= coverage.since && actors.size >= 5,
		total: summaryCount(metrics(content)),
		weeks: weeks(content).map((week) => ({ ...summaryCount(week), start: week.start })),
	};
}

function summaryCount({ counts, breakdown }: ReturnType<typeof metrics>) {
	return {
		pullRequestsOpened: counts.pullRequestsOpened,
		pullRequestsMerged: counts.pullRequestsMerged,
		pullRequestsReviewed: counts.pullRequestsReviewed,
		issuesOpened: counts.issuesOpened,
		comments: counts.comments,
		breakdown,
	};
}

export function workspaceEvents(
	workId: number,
	include: WorkScope,
	offset: number,
	size: number,
): { content: Wire<ActivityWorkEvent>[]; nextCursor?: string } {
	const sourceEvents = sourceWork
		.filter(({ work }) => work?.id === workId)
		.flatMap((row) =>
			row.people.flatMap((person) =>
				include(row, person)
					? row.actions.flatMap(({ kind, count }, action) =>
							Array.from({ length: count }, (_, index) => ({
								id: `70000000-0000-4000-8000-${String(person.id * 100 + action * 10 + index).padStart(12, "0")}`,
								kind,
								person,
								occurredAt: fixtureEventTime(row.lastOccurredAt, kind, workId),
							})),
						)
					: [],
			),
		);
	const events = sourceEvents.sort((left, right) =>
		left.occurredAt.localeCompare(right.occurredAt),
	);
	return {
		content: events.slice(offset, offset + size),
		nextCursor: offset + size < events.length ? String(offset + size) : undefined,
	};
}

function fixtureEventTime(last: string, kind: ActivityKind, workId: number) {
	const delays: Partial<Record<ActivityKind, number>> = {
		PULL_REQUEST_OPENED: 300,
		ISSUE_OPENED: 300,
		REVIEW_APPROVED: 140,
		REVIEW_CHANGES_REQUESTED: 140,
		REVIEW_COMMENTED: 140,
		COMMENTED: 65,
	};
	const minutesBefore = Math.round((delays[kind] ?? 0) * (0.55 + ((workId * 7) % 17) / 8));

	return new Date(Date.parse(last) - minutesBefore * 60_000).toISOString();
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
	isReader = true,
): Wire<ActivityPersonDetail> {
	return {
		...span,
		comparisonAvailable: isReader && span.from >= coverage.since,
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
