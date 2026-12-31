import { addMinutes, startOfDay, subDays } from "date-fns";
import { isVisibleReference } from "@/lib/item-reference";

import type { ActivityWork, RepositoryInfo, Reviewer, UserInfo, WorkItem } from "@/api/types.gen";
import { ACTIVITY_KINDS, type ActivityKind } from "@/areas/work/activity/activity-kind-defs";
import type { ActivityPreset } from "@/areas/work/activity/activity-period";
import { ACTIVITY_RANGE_DEFS } from "@/areas/work/activity/activity-range";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";

import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore, minutesBefore, STORY_NOW, earlierToday } from "./story-clock";

// The reader is Ada. Her pull requests are open or merged, never both.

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
const chen = user(3, "chen", "Chen Wei");

const hephaestusRepo = {
	id: 10,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "10",
		nativeLabel: "hephaestus-build/Hephaestus",
		path: "hephaestus-build/Hephaestus",
		url: "https://github.com/hephaestus-build/Hephaestus",
	}),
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

/** Asked of Ada, with nobody's verdict in yet and a failing check. */
const reviewRequest = pullRequest(100, 2310, "Show open work on the Activity page", {
	author: bob,
	updatedAt: minutesBefore(40),
	checks: "FAILURE",
	reviewers: [reviewer(chen, "COMMENTED"), reviewer(ada, "REQUESTED")],
});

const changesRequestedPullRequest = pullRequest(
	102,
	2301,
	"Retry webhook delivery after a gateway timeout and keep the first failure in the log",
	{
		reviewDecision: "CHANGES_REQUESTED",
		updatedAt: daysBefore(1),
		reviewers: [reviewer(bob, "CHANGES_REQUESTED"), reviewer(chen, "APPROVED")],
	},
);

/** Merged, so it is in the timeline and never in the open work. */
export const mergedPullRequest = pullRequest(
	105,
	2294,
	"Show the review decision beside the reviewers",
	{
		state: "MERGED",
	},
);

// -- GitLab ----------------------------------------------------------------------------------------

const projectUrl = "https://gitlab.example.com/aet/pipelines";
const pipelinesProject = {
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
} satisfies RepositoryInfo;

function gitLabUser(person: UserInfo): UserInfo {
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

type StoryPreset = Exclude<ActivityPreset, "all">;

/** The span a preset counts, ending at the story's clock, as the server reads it. */
export function spanOf(preset: StoryPreset): DateSpan {
	return {
		from: subDays(STORY_NOW, ACTIVITY_RANGE_DEFS[preset].days),
		to: new Date(STORY_NOW),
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
const REVIEW_DECISION_MOVED = onDay(1, 960);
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
	const counts = new Map<ActivityKind, number>();
	const people = new Map<number, UserInfo>();
	for (const { kind, credited } of facts) {
		counts.set(kind, (counts.get(kind) ?? 0) + 1);
		people.set(credited.id, credited);
	}
	return {
		id: item ? `work:${item.id}` : `event:${eventId}`,
		work: item,
		actions: ACTIVITY_KINDS.filter((kind) => counts.has(kind)).map((kind) => ({
			kind,
			count: counts.get(kind) ?? 0,
		})),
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

export const GITLAB_WORK_LOG: ActivityWork[] = WORK_LOG.map((item) => ({
	...item,
	work: item.work && onGitLab(item.work),
	people: item.people.map(gitLabUser),
}));
