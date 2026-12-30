import type {
	ActivityAction,
	ActivityBreakdown,
	ActivityCounts,
	ActivityKind,
	ActivityPeople,
	ActivityPerson,
	ActivityPersonDetail,
	ActivityRepository,
	ActivityTeam,
	ActivityWeek,
	AdmittedWorkDetail,
	AdmittedWorkItem,
	CheckState,
	FigJamDetail,
	GitHubDetail,
	GitLabDetail,
	LabelInfo,
	OutlineDetail,
	ProviderPlace,
	ProviderReference,
	PublicActivity,
	PublicActivityWork,
	RepositoryInfo,
	Reviewer,
	SourceActivity,
	SourceOccurrence,
	TeamInfo,
	UserInfo,
	VisibleReference,
	WorkCheckRuns,
	WorkDiscussion,
	WorkDiscussions,
	WorkItem,
	WorkRelation,
} from "@/api/types.gen";
import { isAvailableReference } from "@/lib/item-reference";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";
import { storyAvatar } from "@/stories/people-story-data";

import {
	buildWorld,
	TOOLS,
	type Tool,
	type World,
	type WorldEvent,
	type WorldItem,
	type WorldLinkKind,
	type WorldMoment,
	type WorldPerson,
	type WorldPlace,
	type WorldRelease,
	type WorldSize,
	type WorldSpot,
} from "./world-model";
import { MONDAY_POINT, practiceReview, versionSha } from "./world-practice";
import { createRandom, type Random } from "./world-random";
import { CHECK_NAMES, LABELS, STICKY_TEXTS, paragraph, threadReply } from "./world-text";

/**
 * The story world in the types of the API, and the selectors that a story starts from:
 * `selectWorkspace`, `selectPlace`, `selectPerson`, `selectItem` and `selectPublicPage`.
 * A read that the API does not have yet comes back as a plain typed object.
 */

const HOSTS: Record<Tool, string> = {
	GITHUB: "github.example",
	GITLAB: "gitlab.example.edu",
	SLACK: "tidewater.slack.example",
	OUTLINE: "docs.tidewater.example",
	FIGMA: "figma.example",
};
const SCM_KINDS = new Set<string>([
	"PULL_REQUEST_OPENED",
	"PULL_REQUEST_MERGED",
	"PULL_REQUEST_CLOSED",
	"REVIEW_APPROVED",
	"REVIEW_CHANGES_REQUESTED",
	"REVIEW_COMMENTED",
	"COMMENTED",
	"CODE_COMMENTED",
	"ISSUE_OPENED",
	"ISSUE_CLOSED",
]);
const UNAVAILABLE: ProviderReference = { availability: "UNAVAILABLE" };
const DAY = 24 * 3_600_000;
const WEEK = 7 * DAY;

const worlds = new Map<WorldSize, World>();
/** The world of one size with the fixed seed and clock, built once. */
export function storyWorld(size: WorldSize = "normal"): World {
	const known = worlds.get(size);
	if (known !== undefined) {
		return known;
	}
	const built = buildWorld({ size });
	worlds.set(size, built);
	return built;
}

function need<T>(value: T | undefined, what: string): T {
	if (value === undefined) {
		throw new Error(`The story world has no ${what}.`);
	}
	return value;
}
const slug = (text: string) => encodeURIComponent(text.toLowerCase().replaceAll(" ", "-"));

export function findPlace(world: World, placeId: string): WorldPlace {
	return need(
		world.places.find((place) => place.id === placeId),
		`place ${placeId}`,
	);
}
export function findPerson(world: World, personId: number): WorldPerson {
	return need(
		world.people.find((person) => person.id === personId),
		`person ${personId}`,
	);
}
export function findItem(world: World, itemId: string): WorldItem {
	return need(
		world.items.find((item) => item.id === itemId),
		`item ${itemId}`,
	);
}

/** The place and everything below it. */
export function placeIdsUnder(world: World, placeId: string): Set<string> {
	const ids = new Set([placeId]);
	for (let grown = true; grown;) {
		grown = false;
		for (const place of world.places) {
			if (place.parentId !== undefined && ids.has(place.parentId) && !ids.has(place.id)) {
				ids.add(place.id);
				grown = true;
			}
		}
	}
	return ids;
}

const scmPlaceUrl = (host: string, place: WorldPlace) =>
	place.kind === "scm.team"
		? `${host}/orgs/${place.path.replace("/", "/teams/")}`
		: `${host}/${place.path}`;
const PLACE_URLS: Record<Tool, (host: string, place: WorldPlace) => string> = {
	GITHUB: scmPlaceUrl,
	GITLAB: scmPlaceUrl,
	SLACK: (host, place) => `${host}/archives/${slug(place.name)}`,
	OUTLINE: (host, place) => `${host}/collection/${slug(place.name)}`,
	FIGMA: (host, place) => `${host}/files/project/${slug(place.name)}`,
};
const placeUrl = (place: WorldPlace): string =>
	PLACE_URLS[place.tool](`https://${HOSTS[place.tool]}`, place);

/** A place as the API names it. A place that the reader may not open keeps only that fact. */
export function placeReference(place: WorldPlace): ProviderPlace {
	if (!place.readable) {
		return { availability: "UNAVAILABLE" };
	}
	const traits = [
		...(place.isPrivate ? [{ code: "PRIVATE", name: "Private" }] : []),
		...(place.isArchived ? [{ code: "ARCHIVED", name: "Archived" }] : []),
	];
	return exampleReference({
		provider: place.tool,
		host: HOSTS[place.tool],
		kind: place.kind,
		id: place.id,
		noun: place.noun,
		title: place.kind === "chat.channel" ? `#${place.name}` : place.name,
		path: place.path,
		url: placeUrl(place),
		traits: traits.length > 0 ? traits : undefined,
	});
}

/** The tool where a person is shown when the caller names none: the first one with an account. */
export function homeTool(person: WorldPerson): Tool {
	return need(
		TOOLS.find((tool) => person.handles[tool] !== undefined),
		`account of person ${person.id}`,
	);
}

export function personReference(
	person: WorldPerson,
	tool: Tool = homeTool(person),
): VisibleReference {
	const handle = person.handles[tool] ?? need(person.handles[homeTool(person)], "handle");
	return exampleReference({
		provider: person.handles[tool] === undefined ? homeTool(person) : tool,
		host: HOSTS[tool],
		kind: "person",
		id: `${tool.toLowerCase()}:${handle}`,
		title: person.name ?? handle,
		nativeLabel: tool === "SLACK" ? `@${handle}` : handle,
		avatarUrl: person.hasAvatar ? storyAvatar(person.id) : undefined,
		url: `https://${HOSTS[tool]}/${slug(handle)}`,
		traits:
			person.kind === "PERSON"
				? undefined
				: [{ code: person.kind, name: person.kind === "BOT" ? "Bot" : "Automation" }],
	});
}

export function userInfo(world: World, personId: number, tool?: Tool): UserInfo {
	const person = findPerson(world, personId);
	const shown = tool !== undefined && person.handles[tool] !== undefined ? tool : homeTool(person);
	return {
		id: person.id,
		login: need(person.handles[shown], "handle"),
		reference: personReference(person, shown),
	};
}

const STATE_NAMES: Record<string, string> = {
	OPEN: "Open",
	MERGED: "Merged",
	CLOSED: "Closed",
	DRAFT: "Draft",
	PUBLISHED: "Published",
	ACTIVE: "Active",
};

const ITEM_URLS: Record<
	WorldItem["kind"],
	(host: string, place: WorldPlace, item: WorldItem) => string
> = {
	"scm.pull_request": (host, place, item) =>
		`${host}/${place.path}/${item.tool === "GITLAB" ? "-/merge_requests" : "pull"}/${item.number ?? 0}`,
	"scm.issue": (host, place, item) =>
		`${host}/${place.path}/${item.tool === "GITLAB" ? "-/issues" : "issues"}/${item.number ?? 0}`,
	"chat.thread": (host, place, item) =>
		`${host}/archives/${slug(place.name)}/p${item.createdAt.getTime()}`,
	"docs.document": (host, _place, item) => `${host}/doc/${slug(item.title)}-${item.sequence}`,
	"design.board": (host, _place, item) => `${host}/board/${item.sequence}/${slug(item.title)}`,
};
function itemUrl(world: World, item: WorldItem): string {
	return ITEM_URLS[item.kind](`https://${HOSTS[item.tool]}`, findPlace(world, item.placeId), item);
}

/** A piece of work as the API names it; only its existence when the reader may not open it. */
export function itemReference(world: World, item: WorldItem): ProviderReference {
	if (!item.readable) {
		return UNAVAILABLE;
	}
	return visibleItemReference(world, item);
}

function visibleItemReference(world: World, item: WorldItem): VisibleReference {
	const place = findPlace(world, item.placeId);
	const draft = item.isDraft && item.state === "OPEN";
	const code = draft ? "DRAFT" : item.state;
	const mark = item.kind === "scm.pull_request" && item.tool === "GITLAB" ? "!" : "#";
	return exampleReference({
		provider: item.tool,
		host: HOSTS[item.tool],
		kind: item.kind,
		id: item.id,
		itemId: item.id,
		title: item.title,
		nativeLabel: item.number === undefined ? undefined : `${mark}${item.number}`,
		path: item.number === undefined ? place.path : `${place.path}${mark}${item.number}`,
		url: itemUrl(world, item),
		state: { code, name: STATE_NAMES[code] ?? code, observedAt: item.updatedAt },
		place: placeReference(place),
	});
}

function labelInfo(item: WorldItem, name: string): LabelInfo {
	const index = LABELS.findIndex((label) => label.name === name);
	return {
		id: index + 1,
		color: LABELS[index]?.color ?? "ededed",
		reference: exampleReference({
			provider: item.tool,
			host: HOSTS[item.tool],
			kind: "scm.label",
			id: `label:${name}`,
			title: name,
		}),
	};
}

export function repositoryInfo(world: World, place: WorldPlace): RepositoryInfo {
	return {
		id: world.places.indexOf(place) + 1,
		description: place.description,
		hiddenFromContributions: false,
		reference: placeReference(place),
	};
}

/** When a review was asked for and by whom. The generated `Reviewer` of this branch does not carry it yet. */
export type RequestedReviewer = Reviewer & { requestedAt?: Date; requestedBy?: UserInfo };
export type WorldWorkItem = Omit<WorkItem, "reviewers"> & {
	reviewers?: RequestedReviewer[];
	milestone?: string;
};

/** A pull request, merge request or issue as the work lists read it. */
export function workItem(world: World, item: WorldItem): WorldWorkItem {
	return {
		id: item.sequence,
		milestone: item.milestone,
		type: item.kind === "scm.issue" ? "ISSUE" : "PULL_REQUEST",
		state: item.scmState ?? "OPEN",
		isDraft: item.isDraft,
		author: item.authorId === undefined ? undefined : userInfo(world, item.authorId, item.tool),
		checks: item.checks,
		createdAt: item.createdAt,
		updatedAt: item.updatedAt,
		reference: itemReference(world, item),
		repository: repositoryInfo(world, findPlace(world, item.placeId)),
		reviewDecision: item.reviewDecision,
		reviewers: item.reviewers.map((reviewer) => ({
			state: reviewer.state,
			user: userInfo(world, reviewer.personId, item.tool),
			requestedAt: reviewer.requestedAt,
			requestedBy:
				reviewer.requestedById === undefined
					? undefined
					: userInfo(world, reviewer.requestedById, item.tool),
		})),
		requestedTeams: item.requestedTeamIds.map((teamId) => {
			const team = findPlace(world, teamId);
			return { id: world.places.indexOf(team) + 1, reference: placeReference(team) };
		}),
	};
}

export interface WorldScope {
	/** A place with everything below it. */
	placeId?: string;
	personId?: number;
	tool?: Tool;
	/** Leave out what the reader may not open. Default: it stays, as work that exists. */
	readableOnly?: boolean;
}

/**
 * Whether work belongs to a place. A team has no work of its own: its work is what its members,
 * and the members of the teams below it, opened in the team's tool.
 */
function inPlace(world: World, placeId: string): (item: WorldItem) => boolean {
	const place = findPlace(world, placeId);
	const ids = placeIdsUnder(world, placeId);
	if (place.kind !== "scm.team") {
		return (item) => ids.has(item.placeId);
	}
	const members = new Set(
		world.places.filter((entry) => ids.has(entry.id)).flatMap((entry) => entry.memberIds),
	);
	return (item) =>
		item.tool === place.tool && item.authorId !== undefined && members.has(item.authorId);
}

export function itemsIn(world: World, scope: WorldScope = {}): WorldItem[] {
	const here = scope.placeId === undefined ? () => true : inPlace(world, scope.placeId);
	const { personId, tool } = scope;
	return world.items.filter(
		(item) =>
			here(item) &&
			(tool === undefined || item.tool === tool) &&
			(personId === undefined || item.participantIds.includes(personId)) &&
			(scope.readableOnly !== true || item.readable),
	);
}

function eventsByItem(world: World): Map<string, WorldEvent[]> {
	const byItem = new Map<string, WorldEvent[]>();
	for (const event of world.events) {
		const list = byItem.get(event.itemId);
		if (list === undefined) {
			byItem.set(event.itemId, [event]);
		} else {
			list.push(event);
		}
	}
	return byItem;
}
const eventIndexes = new WeakMap<World, Map<string, WorldEvent[]>>();
export function eventsOf(world: World, itemId: string): WorldEvent[] {
	let index = eventIndexes.get(world);
	if (index === undefined) {
		index = eventsByItem(world);
		eventIndexes.set(world, index);
	}
	return index.get(itemId) ?? [];
}

const DECISIONS: Record<string, string> = {
	REVIEW_APPROVED: "APPROVED",
	REVIEW_CHANGES_REQUESTED: "CHANGES_REQUESTED",
};

function occurrence(world: World, item: WorldItem, event: WorldEvent): SourceOccurrence {
	return {
		kind: event.kind,
		occurredAt: event.at,
		actor:
			event.actorId === undefined
				? undefined
				: personReference(findPerson(world, event.actorId), item.tool),
		decision: DECISIONS[event.kind],
		url: itemUrl(world, item),
	};
}

function actionsOf(events: WorldEvent[]): { kind: string; count: number }[] {
	const counts = new Map<string, number>();
	for (const event of events) {
		counts.set(event.kind, (counts.get(event.kind) ?? 0) + 1);
	}
	return [...counts].map(([kind, count]) => ({ kind, count }));
}

/** A readable piece of work of any tool, as the activity list reads it. At most 20 occurrences. */
export function sourceActivity(world: World, item: WorldItem): SourceActivity {
	const events = eventsOf(world, item.id);
	const shown = events.slice(-20);
	return {
		itemId: item.id,
		reference: visibleItemReference(world, item),
		author:
			item.authorId === undefined
				? undefined
				: personReference(findPerson(world, item.authorId), item.tool),
		actions: actionsOf(events),
		occurrences: shown.map((event) => occurrence(world, item, event)),
		omitted: events.length - shown.length,
		hasLinkedWork: item.links.length > 0,
		outcome: practiceReview(world, item)?.outcome,
		labels: item.labels.map((name) => labelInfo(item, name)),
		participants: item.participantIds.map((personId) =>
			personReference(findPerson(world, personId), item.tool),
		),
		pipelineStatus: item.checks,
		approvalCount: item.reviewers.filter((reviewer) => reviewer.state === "APPROVED").length,
		replyCount: item.kind === "chat.thread" ? item.commentCount : undefined,
		stickyCount: item.kind === "design.board" ? item.commentCount : undefined,
	};
}

export function admittedItem(world: World, item: WorldItem): AdmittedWorkItem {
	const last = eventsOf(world, item.id).at(-1);
	return {
		id: item.id,
		kind: item.kind,
		lastActivityAt: last?.at ?? item.updatedAt,
		lastActivityKind: last?.kind,
		reference: visibleItemReference(world, item),
	};
}

function sha(world: World, text: string): string {
	const random = createRandom(world.seed).fork(text);
	return Array.from({ length: 40 }, () => random.int(0, 15).toString(16)).join("");
}

function checkGroup(index: number): string {
	if (index < 4) {
		return "CI";
	}
	return index < 12 ? "Tests" : "Release";
}
function checkRunState(random: Random, pending: boolean, failing: boolean): string {
	if (pending) {
		return "IN_PROGRESS";
	}
	if (failing) {
		return "FAILURE";
	}
	return random.chance(0.05) ? "SKIPPED" : "SUCCESS";
}

function checkRuns(world: World, item: WorldItem): WorkCheckRuns | undefined {
	if (item.checks === undefined) {
		return undefined;
	}
	const random = createRandom(world.seed).fork(`checks:${item.id}`);
	const failing =
		item.checks === "FAILURE" ? random.int(0, Math.max(0, item.checkRunCount - 1)) : -1;
	return {
		sha: sha(world, `head:${item.id}`),
		observedAt: item.updatedAt,
		complete: item.checks !== "PENDING",
		runs: Array.from({ length: item.checkRunCount }, (_, index) => {
			const pending = item.checks === "PENDING" && index >= item.checkRunCount - 2;
			const startedAt = new Date(item.updatedAt.getTime() - random.int(4, 40) * 60_000);
			return {
				name:
					index < CHECK_NAMES.length
						? need(CHECK_NAMES[index], "check")
						: `e2e / shard ${index - CHECK_NAMES.length + 1} of ${item.checkRunCount - CHECK_NAMES.length}`,
				group: checkGroup(index),
				state: checkRunState(random, pending, index === failing),
				finished: !pending,
				startedAt,
				finishedAt: pending
					? undefined
					: new Date(startedAt.getTime() + random.int(20, 1500) * 1000),
			};
		}),
	};
}

/** The places in this work that name other work, and where other work is named in it. */
function spotsIn(world: World, item: WorldItem): WorldSpot[] {
	const named = world.items.flatMap((other) =>
		other.links.filter((link) => link.itemId === item.id).map((link) => link.to),
	);
	return [...item.links.map((link) => link.from), ...named].filter((spot) => spot !== undefined);
}

/** A comment that names other work, as a thread without a line. */
function mentionThreads(world: World, item: WorldItem): WorkDiscussions["threads"] {
	return spotsIn(world, item)
		.filter((spot) => spot.part === "COMMENT")
		.map((spot) => ({
			id: spot.id,
			comments: [
				{
					id: `${spot.id}-1`,
					createdAt: spot.at,
					author:
						spot.authorId === undefined
							? undefined
							: personReference(findPerson(world, spot.authorId), item.tool),
					body: spot.text,
				},
			],
		}));
}

/** The reviewer asked for a test on the line that Hephaestus points to, one version earlier. */
function pinToPoint(world: World, item: WorldItem, threads: WorkDiscussions["threads"]): void {
	const [first] = threads;
	if (item.id !== world.picks.mondayPullRequest || first === undefined) {
		return;
	}
	first.anchor = {
		path: MONDAY_POINT.path,
		line: MONDAY_POINT.lineBefore,
		side: "RIGHT",
		original: true,
		sha: versionSha(world, item.id, 2),
	};
	first.outdated = true;
	first.resolved = false;
	const texts = [
		"What happens when the same reading comes twice in one batch? I see no test for it.",
		"Right, the test only covers two batches. I will add one.",
	];
	for (const [index, comment] of first.comments.entries()) {
		comment.body = texts[index] ?? comment.body;
	}
}

function reviewThreads(world: World, item: WorldItem): WorkDiscussions {
	const random = createRandom(world.seed).fork(`threads:${item.id}`);
	const notes = eventsOf(world, item.id).filter((event) => event.kind === "CODE_COMMENTED");
	const limit = 40;
	const threads: WorkDiscussions["threads"] = [];
	for (let index = 0; index < notes.length && threads.length < limit;) {
		const roll = random.chance(0.6) ? 1 : random.int(2, 5);
		const size = Math.min(
			notes.length - index,
			item.id === world.picks.mondayPullRequest ? 2 : roll,
		);
		const path = `src/${random.pick(["ingest", "api", "ui", "cli"])}/${random.pick(["batch_writer", "station_page", "retention", "alerts"])}.${random.pick(["py", "ts", "tsx"])}`;
		threads.push({
			id: `${item.id}-t${threads.length + 1}`,
			resolved: item.state === "OPEN" ? random.chance(0.4) : random.chance(0.85),
			outdated: random.chance(0.5),
			anchor: {
				path,
				line: random.int(4, 480),
				side: "RIGHT",
				original: false,
				sha: sha(world, `head:${item.id}`),
			},
			comments: notes.slice(index, index + size).map((event, reply) => ({
				id: `${item.id}-c${index + reply + 1}`,
				createdAt: event.at,
				author:
					event.actorId === undefined
						? undefined
						: personReference(findPerson(world, event.actorId), item.tool),
				body: reply === 0 ? paragraph(random, random.chance(0.7) ? 1 : 3) : threadReply(random),
			})),
		});
		index += size;
	}
	pinToPoint(world, item, threads);
	return {
		threads: [...threads, ...mentionThreads(world, item)],
		partial: notes.length > 0 && threads.length === limit,
	};
}

function scmDetail(world: World, item: WorldItem): GitHubDetail {
	const random = createRandom(world.seed).fork(`detail:${item.id}`);
	const change = item.kind === "scm.pull_request";
	const text = item.hasBody
		? paragraph(random, Math.max(1, Math.round(random.logNormal(4, 0.9))))
		: undefined;
	const described = spotsIn(world, item).find((spot) => spot.part === "DESCRIPTION");
	const head = practiceReview(world, item)?.versions.at(-1)?.sha ?? sha(world, `head:${item.id}`);
	return {
		work: workItem(world, item),
		body: described === undefined ? text : `${described.text}\n\n${text ?? ""}`.trim(),
		labels: item.labels.map((name) => labelInfo(item, name)),
		additions: change ? item.additions : undefined,
		deletions: change ? item.deletions : undefined,
		changedFiles: change ? item.changedFiles : undefined,
		headSha: change ? head : undefined,
		sourceBranch: item.branch,
		targetBranch: change ? "main" : undefined,
		checkRuns: change ? checkRuns(world, item) : undefined,
		discussions: reviewThreads(world, item),
	};
}

const PIPELINE_STATUS: Partial<Record<CheckState, string>> = {
	SUCCESS: "success",
	FAILURE: "failed",
	PENDING: "running",
};

function gitLabDetail(world: World, item: WorldItem): GitLabDetail {
	const total = item.checks === undefined ? 0 : 40 + (item.sequence % 90);
	const failed = item.checks === "FAILURE" ? 1 + (item.sequence % 4) : 0;
	return {
		...scmDetail(world, item),
		pipelineStatus: item.checks === undefined ? undefined : PIPELINE_STATUS[item.checks],
		pipelineUrl: item.checks === undefined ? undefined : `${itemUrl(world, item)}/pipelines`,
		testReport:
			total === 0
				? undefined
				: {
						sha: sha(world, `head:${item.id}`),
						total,
						failed,
						errors: 0,
						skipped: 2,
						passed: total - failed - 2,
						partial: false,
						suites: [
							{
								name: "backend",
								total: total - 12,
								failed,
								errors: 0,
								skipped: 2,
								passed: total - 14 - failed,
							},
							{ name: "frontend", total: 12, failed: 0, errors: 0, skipped: 0, passed: 12 },
						],
					},
	};
}

function slackDiscussion(world: World, item: WorldItem): WorkDiscussion {
	const random = createRandom(world.seed).fork(`messages:${item.id}`);
	const events = eventsOf(world, item.id);
	const spots = new Map(spotsIn(world, item).map((spot) => [spot.id, spot.text]));
	const limit = 50;
	return {
		threadTs: (item.createdAt.getTime() / 1000).toFixed(6),
		partial: events.length > limit,
		messages: events.slice(0, limit).map((event, index) => {
			const person = event.actorId === undefined ? undefined : findPerson(world, event.actorId);
			const ts = (event.at.getTime() / 1000).toFixed(6);
			return {
				ts,
				sentAt: event.at,
				author: person?.handles.SLACK ?? "unknown",
				authorName: person?.name,
				text: index === 0 ? item.title : (spots.get(ts) ?? threadReply(random)),
				reply: index > 0,
				edited: random.chance(0.08),
				details: random.chance(0.25)
					? {
							observedAt: item.updatedAt,
							files: [],
							reactions: {
								[random.pick(["eyes", "white_check_mark", "+1", "tada"])]: random.int(1, 6),
							},
						}
					: undefined,
			};
		}),
	};
}

function outlineDetail(world: World, item: WorldItem): OutlineDetail {
	const random = createRandom(world.seed).fork(`document:${item.id}`);
	const events = eventsOf(world, item.id);
	const person = (event: WorldEvent) =>
		personReference(findPerson(world, event.actorId ?? world.cast.maintainer), "OUTLINE");
	const sections = Math.max(1, Math.round(random.logNormal(4, 0.8)));
	return {
		author:
			item.authorId === undefined
				? undefined
				: personReference(findPerson(world, item.authorId), "OUTLINE"),
		publishedAt: events.find((event) => event.kind === "PUBLISHED")?.at,
		revision: `${item.id}-r${item.commits}`,
		revisions: events
			.filter((event) => event.kind === "REVISED")
			.map((event, index) => ({
				id: `${item.id}-r${index + 1}`,
				createdAt: event.at,
				author: person(event),
			})),
		comments: events
			.filter((event) => event.kind === "COMMENTED")
			.map((event, index) => ({
				id: `${item.id}-c${index + 1}`,
				createdAt: event.at,
				updatedAt: event.at,
				author: person(event),
				body: threadReply(random),
				resolvedAt: random.chance(0.4) ? item.updatedAt : undefined,
			})),
		text: [
			...spotsIn(world, item)
				.filter((spot) => spot.part === "PASSAGE")
				.map((spot) => spot.text),
			...(item.title.startsWith("Decision:")
				? [`## Decision\n\n${item.title.slice(10)}. ${paragraph(random, 2)}`]
				: []),
			...Array.from(
				{ length: sections },
				(_, index) =>
					`## ${random.pick(["Context", "What happened", "Decision", "Steps", "Open questions", "Timeline", "Who does what", "Checklist"])}${index > 7 ? ` ${index}` : ""}\n\n${paragraph(random, random.int(2, 7))}`,
			),
		].join("\n\n"),
	};
}

function figJamDetail(world: World, item: WorldItem): FigJamDetail {
	const random = createRandom(world.seed).fork(`board:${item.id}`);
	// The tool reports no author event for a note, only the name on it.
	const authors = world.people.filter(
		(person) => person.kind === "PERSON" && person.handles.FIGMA !== undefined,
	);
	const titles = ["Went well", "To improve", "Ideas", "Actions", "Questions"];
	const sectionCount = Math.min(titles.length, Math.max(1, Math.ceil(item.commentCount / 9)));
	const notes = Array.from({ length: item.commentCount }, (_, index) => index);
	return {
		submittedAt: item.updatedAt,
		submittedBy:
			item.authorId === undefined
				? undefined
				: personReference(findPerson(world, item.authorId), "FIGMA"),
		sections: titles.slice(0, sectionCount).map((title, section) => ({
			id: `${item.id}-s${section + 1}`,
			title,
			notes: [],
			bounds: { x: section * 1300, y: 0, width: 1200, height: 900 },
			elements: notes
				.filter((note) => note % sectionCount === section)
				.map((note, index) => {
					const author = random.chance(0.9) ? random.pick(authors) : undefined;
					return {
						id: `${item.id}-n${note + 1}`,
						kind: "STICKY",
						text: random.pick(STICKY_TEXTS),
						color: random.pick(["yellow", "green", "blue", "pink", "orange"]),
						authorName: author?.name ?? author?.handles.FIGMA,
						bounds: {
							x: section * 1300 + 40 + (index % 5) * 220,
							y: 80 + Math.floor(index / 5) * 220,
							width: 200,
							height: 200,
						},
					};
				}),
		})),
	};
}

export interface WorldLink {
	kind: WorldLinkKind | "LINKED_FROM";
	item: WorldItem;
	reference: ProviderReference;
	/** Where the work that was asked for names the other one. */
	here?: WorldSpot;
	/** Where the other work names it. */
	there?: WorldSpot;
}

/** Everything that a piece of work is connected to, in both directions and across tools. */
export function linksOf(world: World, item: WorldItem): WorldLink[] {
	const out = item.links.map((link) => {
		const target = findItem(world, link.itemId);
		return {
			kind: link.kind,
			item: target,
			reference: itemReference(world, target),
			here: link.from,
			there: link.to,
		};
	});
	const back = world.items.flatMap((other) =>
		other.links
			.filter((link) => link.itemId === item.id)
			.map((link) => ({
				kind: "LINKED_FROM" as const,
				item: other,
				reference: itemReference(world, other),
				here: link.to,
				there: link.from,
			})),
	);
	return [...out, ...back];
}

/** The detail read of one readable piece of work, in the layout of its tool. */
export function workDetail(world: World, item: WorldItem): AdmittedWorkDetail {
	const review = practiceReview(world, item);
	const events = eventsOf(world, item.id);
	const shown = events.slice(-200);
	const relations: WorkRelation[] = linksOf(world, item)
		.filter(
			(link) =>
				link.item.readable &&
				link.item.kind.startsWith("scm.") &&
				(link.kind === "CLOSES" || link.kind === "LINKED_FROM"),
		)
		.map((link) => ({
			kind: link.kind === "CLOSES" ? "CLOSES" : "CLOSED_BY",
			item: admittedItem(world, link.item),
		}));
	const scm = item.kind === "scm.pull_request" || item.kind === "scm.issue";
	return {
		asOf: world.now,
		item: admittedItem(world, item),
		history: shown.map((event) => occurrence(world, item, event)),
		omitted: events.length - shown.length,
		relations,
		outcome: review?.outcome,
		results: review?.results,
		github: scm && item.tool === "GITHUB" ? scmDetail(world, item) : undefined,
		gitlab: scm && item.tool === "GITLAB" ? gitLabDetail(world, item) : undefined,
		discussion: item.kind === "chat.thread" ? slackDiscussion(world, item) : undefined,
		outline: item.kind === "docs.document" ? outlineDetail(world, item) : undefined,
		figma: item.kind === "design.board" ? figJamDetail(world, item) : undefined,
	};
}

// Counts

const EMPTY_BREAKDOWN: ActivityBreakdown = {
	approvals: 0,
	changeRequests: 0,
	codeComments: 0,
	commentReviews: 0,
	discussionComments: 0,
	issuesClosed: 0,
	pullRequestsClosed: 0,
};

interface Tally {
	counts: ActivityCounts;
	breakdown: ActivityBreakdown;
	actions: Map<ActivityKind, number>;
	first?: Date;
	last?: WorldEvent;
}

function isActivityKind(kind: string): kind is ActivityKind {
	return SCM_KINDS.has(kind);
}

interface Sums {
	counts: ActivityCounts;
	breakdown: ActivityBreakdown;
	reviewed: Set<string>;
	helped: Set<number>;
}
const review =
	(field: "approvals" | "changeRequests" | "commentReviews") =>
	(sums: Sums, event: WorldEvent, author?: number, personId?: number) => {
		sums.breakdown[field] += 1;
		sums.reviewed.add(event.itemId);
		if (author !== undefined && author !== personId) {
			sums.helped.add(author);
		}
	};
const COUNTERS: Record<
	ActivityKind,
	(sums: Sums, event: WorldEvent, author?: number, personId?: number) => void
> = {
	PULL_REQUEST_OPENED: (sums) => {
		sums.counts.pullRequestsOpened += 1;
	},
	PULL_REQUEST_MERGED: (sums) => {
		sums.counts.pullRequestsMerged += 1;
	},
	PULL_REQUEST_CLOSED: (sums) => {
		sums.breakdown.pullRequestsClosed += 1;
	},
	ISSUE_OPENED: (sums) => {
		sums.counts.issuesOpened += 1;
	},
	ISSUE_CLOSED: (sums) => {
		sums.breakdown.issuesClosed += 1;
	},
	COMMENTED: (sums) => {
		sums.breakdown.discussionComments += 1;
		sums.counts.comments += 1;
	},
	CODE_COMMENTED: (sums) => {
		sums.breakdown.codeComments += 1;
		sums.counts.comments += 1;
	},
	REVIEW_APPROVED: review("approvals"),
	REVIEW_CHANGES_REQUESTED: review("changeRequests"),
	REVIEW_COMMENTED: review("commentReviews"),
};

function tally(world: World, events: WorldEvent[], personId?: number): Tally {
	const authors = authorsOf(world);
	const sums: Sums = {
		counts: {
			activeWeeks: 0,
			comments: 0,
			contributions: 0,
			issuesOpened: 0,
			peopleHelped: 0,
			pullRequestsMerged: 0,
			pullRequestsOpened: 0,
			pullRequestsReviewed: 0,
		},
		breakdown: { ...EMPTY_BREAKDOWN },
		reviewed: new Set(),
		helped: new Set(),
	};
	const actions = new Map<ActivityKind, number>();
	const weeks = new Set<number>();
	for (const event of events) {
		if (isActivityKind(event.kind)) {
			actions.set(event.kind, (actions.get(event.kind) ?? 0) + 1);
			weeks.add(Math.floor((event.at.getTime() - world.from.getTime()) / WEEK));
			sums.counts.contributions += 1;
			COUNTERS[event.kind](sums, event, authors.get(event.itemId), personId);
		}
	}
	sums.counts.activeWeeks = weeks.size;
	sums.counts.pullRequestsReviewed = sums.reviewed.size;
	sums.counts.peopleHelped = sums.helped.size;
	return {
		counts: sums.counts,
		breakdown: sums.breakdown,
		actions,
		first: events[0]?.at,
		last: events.at(-1),
	};
}

const authorIndexes = new WeakMap<World, Map<string, number | undefined>>();
function authorsOf(world: World): Map<string, number | undefined> {
	let index = authorIndexes.get(world);
	if (index === undefined) {
		index = new Map(world.items.map((item) => [item.id, item.authorId]));
		authorIndexes.set(world, index);
	}
	return index;
}

const toActions = (actions: Map<ActivityKind, number>): ActivityAction[] =>
	[...actions].map(([kind, count]) => ({ kind, count }));

function scmEventsIn(world: World, scope: WorldScope): WorldEvent[] {
	const items = new Set(
		itemsIn(world, { placeId: scope.placeId, tool: scope.tool, readableOnly: true })
			.filter((item) => item.kind.startsWith("scm."))
			.map((item) => item.id),
	);
	return world.events.filter(
		(event) =>
			items.has(event.itemId) &&
			event.at >= world.from &&
			isActivityKind(event.kind) &&
			(scope.personId === undefined || event.actorId === scope.personId),
	);
}

function byWeek(world: World, events: WorldEvent[]): WorldEvent[][] {
	const weeks: WorldEvent[][] = world.weekStarts.map(() => []);
	for (const event of events) {
		weeks[Math.floor((event.at.getTime() - world.from.getTime()) / WEEK)]?.push(event);
	}
	return weeks;
}

function activityRepository(world: World, place: WorldPlace): ActivityRepository {
	return {
		id: world.places.indexOf(place) + 1,
		key: place.id,
		reference: placeReference(place),
	};
}

function activityPerson(world: World, person: WorldPerson, events: WorldEvent[]): ActivityPerson {
	const total = tally(world, events, person.id);
	const lastItem = total.last === undefined ? undefined : findItem(world, total.last.itemId);
	return {
		person: userInfo(world, person.id),
		kind: person.kind,
		counts: total.counts,
		firstContributionAt: total.first,
		weeks: byWeek(world, events).map((week, index) => ({
			start: need(world.weekStarts[index], "week"),
			contributions: week.length,
		})),
		lastWork:
			total.last === undefined || lastItem === undefined
				? undefined
				: {
						occurredAt: total.last.at,
						work: {
							isDraft: lastItem.isDraft,
							state: lastItem.scmState ?? "OPEN",
							type: lastItem.kind === "scm.issue" ? "ISSUE" : "PULL_REQUEST",
							reference: itemReference(world, lastItem),
							repository: activityRepository(world, findPlace(world, lastItem.placeId)),
						},
					},
	};
}

/** The people read of a workspace or of one place: who did what in the 26 weeks. */
export function activityPeople(world: World, scope: WorldScope = {}): ActivityPeople {
	const events = scmEventsIn(world, scope);
	const byPerson = new Map<number, WorldEvent[]>();
	for (const event of events) {
		if (event.actorId !== undefined) {
			byPerson.set(event.actorId, [...(byPerson.get(event.actorId) ?? []), event]);
		}
	}
	const rows = world.people
		.filter((person) => byPerson.has(person.id))
		.map((person) => activityPerson(world, person, byPerson.get(person.id) ?? []));
	const placeIds = scope.placeId === undefined ? undefined : placeIdsUnder(world, scope.placeId);
	const inScope = world.places.filter(
		(place) =>
			place.readable &&
			(placeIds === undefined || placeIds.has(place.id)) &&
			(scope.tool === undefined || place.tool === scope.tool),
	);
	const repositories = inScope.filter((place) => place.kind === "scm.repository");
	const teams: ActivityTeam[] = inScope
		.filter((place) => place.kind === "scm.team")
		.map((place) => {
			const parent = place.parentId === undefined ? undefined : findPlace(world, place.parentId);
			return {
				id: world.places.indexOf(place) + 1,
				key: place.id,
				parentId: parent?.kind === "scm.team" ? world.places.indexOf(parent) + 1 : undefined,
				reference: placeReference(place),
			};
		});
	const days = new Map<number, WorldEvent[]>();
	for (const event of events) {
		const day = Math.floor(event.at.getTime() / 86_400_000) * 86_400_000;
		days.set(day, [...(days.get(day) ?? []), event]);
	}
	return {
		from: world.from,
		to: world.now,
		people: rows.filter((row) => row.kind === "PERSON"),
		automation: rows.filter((row) => row.kind !== "PERSON"),
		repositories: repositories.map((place) => activityRepository(world, place)),
		teams,
		coverage: {
			totalRepositories: repositories.length,
			completeRepositories: Math.max(0, repositories.length - 1),
			since: world.from,
		},
		highlights: {
			firstContributors: world.people
				.filter(
					(person) => person.kind === "PERSON" && person.activeFrom > 0 && byPerson.has(person.id),
				)
				.map((person) => person.id),
		},
		actionSeries: {
			weeks: byWeek(world, events).map((week, index) => ({
				start: need(world.weekStarts[index], "week"),
				actions: toActions(tally(world, week).actions),
			})),
			days: [...days].map(([day, list]) => ({
				start: new Date(day),
				actions: toActions(tally(world, list).actions),
			})),
		},
	};
}

/** One person's read: counts, weeks and repositories. */
export function activityPersonDetail(
	world: World,
	personId: number,
	scope: WorldScope = {},
): ActivityPersonDetail {
	const person = findPerson(world, personId);
	const events = scmEventsIn(world, { ...scope, personId });
	const total = tally(world, events, personId);
	const weeks: ActivityWeek[] = byWeek(world, events).map((week, index) => {
		const part = tally(world, week, personId);
		return {
			start: need(world.weekStarts[index], "week"),
			counts: part.counts,
			breakdown: part.breakdown,
		};
	});
	const byPlace = new Map<string, WorldEvent[]>();
	for (const event of events) {
		const { placeId } = findItem(world, event.itemId);
		byPlace.set(placeId, [...(byPlace.get(placeId) ?? []), event]);
	}
	return {
		person: userInfo(world, personId),
		kind: person.kind,
		from: world.from,
		to: world.now,
		counts: total.counts,
		breakdown: total.breakdown,
		firstContributionAt: total.first,
		weeks,
		repositories: [...byPlace].map(([placeId, list]) => {
			const part = tally(world, list, personId);
			return {
				repository: activityRepository(world, findPlace(world, placeId)),
				counts: part.counts,
				breakdown: part.breakdown,
			};
		}),
		actionSeries: {
			weeks: byWeek(world, events).map((week, index) => ({
				start: need(world.weekStarts[index], "week"),
				actions: toActions(tally(world, week).actions),
			})),
			days: [],
		},
	};
}

export interface WorldWeek {
	start: Date;
	opened: number;
	merged: number;
	closed: number;
	reviews: number;
	comments: number;
	messages: number;
	documentEdits: number;
	/** Times that somebody submitted a board. The tool reports no single note. */
	boardSubmissions: number;
	activePeople: number;
	/** Pull requests and merge requests that were open when the week ended. */
	openAtEnd: number;
	/** Hours from opening to the first review of a person, for work opened this week; the median. */
	medianHoursToFirstReview?: number;
	releases: WorldRelease[];
	moments: WorldMoment[];
}

/** The flow of each week in a scope, across the tools. The API has no read of this shape yet. */
/** Hours from opening to the first review of a person, for the changes opened in a week; the median. */
function medianWait(
	world: World,
	week: WorldEvent[],
	itemById: Map<string, WorldItem>,
): number | undefined {
	const waits: number[] = [];
	for (const event of week.filter((entry) => entry.kind === "PULL_REQUEST_OPENED")) {
		const authorId = itemById.get(event.itemId)?.authorId;
		const first = eventsOf(world, event.itemId).find(
			(other) =>
				other.kind.startsWith("REVIEW_") &&
				other.actorId !== authorId &&
				other.actorId !== world.cast.reviewBot,
		);
		if (first !== undefined) {
			waits.push((first.at.getTime() - event.at.getTime()) / 3_600_000);
		}
	}
	waits.sort((first, second) => first - second);
	return waits[Math.floor((waits.length - 1) / 2)];
}

export function weeklyFlow(world: World, scope: WorldScope = {}): WorldWeek[] {
	const items = itemsIn(world, { ...scope, personId: undefined });
	const itemById = new Map(items.map((item) => [item.id, item]));
	const events = world.events.filter(
		(event) =>
			itemById.has(event.itemId) &&
			event.at >= world.from &&
			(scope.personId === undefined || event.actorId === scope.personId),
	);
	const changes = items.filter((item) => item.kind === "scm.pull_request");
	return byWeek(world, events).map((week, index) => {
		const start = need(world.weekStarts[index], "week");
		const end = Math.min(world.now.getTime(), start.getTime() + WEEK);
		const count = (...kinds: string[]) => week.filter((event) => kinds.includes(event.kind)).length;
		const on = (itemKind: string, ...kinds: string[]) =>
			week.filter(
				(event) =>
					itemById.get(event.itemId)?.kind === itemKind &&
					(kinds.length === 0 || kinds.includes(event.kind)),
			).length;
		return {
			start,
			opened: count("PULL_REQUEST_OPENED", "ISSUE_OPENED"),
			merged: count("PULL_REQUEST_MERGED"),
			closed: count("PULL_REQUEST_CLOSED", "ISSUE_CLOSED"),
			reviews: count("REVIEW_APPROVED", "REVIEW_CHANGES_REQUESTED", "REVIEW_COMMENTED"),
			comments: count("COMMENTED", "CODE_COMMENTED"),
			messages: on("chat.thread"),
			documentEdits: on("docs.document", "CREATED", "REVISED", "PUBLISHED"),
			boardSubmissions: on("design.board"),
			activePeople: new Set(week.map((event) => event.actorId).filter((id) => id !== undefined))
				.size,
			openAtEnd: changes.filter(
				(item) =>
					item.createdAt.getTime() <= end &&
					(item.closedAt === undefined || item.closedAt.getTime() > end),
			).length,
			medianHoursToFirstReview: medianWait(world, week, itemById),
			releases: world.releases.filter(
				(release) =>
					itemPlaceIn(scope, world, release.placeId) &&
					release.publishedAt.getTime() >= start.getTime() &&
					release.publishedAt.getTime() < end,
			),
			moments: world.calendar.filter(
				(moment) => moment.fromWeek <= index && moment.toWeek >= index,
			),
		};
	});
}

function itemPlaceIn(scope: WorldScope, world: World, placeId: string): boolean {
	return scope.placeId === undefined || placeIdsUnder(world, scope.placeId).has(placeId);
}

// Selectors for a story

export interface WorldTotals {
	open: number;
	openOlderThan30Days: number;
	waitingForReview: number;
	mergedLast7Days: number;
	mergedPrevious7Days: number;
	notOpenToReader: number;
	people: number;
	automation: number;
}

function totals(world: World, items: WorldItem[]): WorldTotals {
	const now = world.now.getTime();
	const changes = items.filter((item) => item.kind === "scm.pull_request");
	const open = items.filter((item) => item.state === "OPEN" && item.kind.startsWith("scm."));
	const mergedIn = (fromDay: number, toDay: number) =>
		changes.filter(
			(item) =>
				item.state === "MERGED" &&
				item.closedAt !== undefined &&
				now - item.closedAt.getTime() <= fromDay * 86_400_000 &&
				now - item.closedAt.getTime() > toDay * 86_400_000,
		).length;
	const participants = new Set(items.flatMap((item) => item.participantIds));
	const kinds = world.people.filter((person) => participants.has(person.id));
	return {
		open: open.length,
		openOlderThan30Days: open.filter((item) => now - item.createdAt.getTime() > 30 * 86_400_000)
			.length,
		waitingForReview: changes.filter(
			(item) =>
				item.state === "OPEN" &&
				!item.isDraft &&
				item.reviewers.every(
					(reviewer) =>
						reviewer.state === "REQUESTED" || reviewer.personId === world.cast.reviewBot,
				),
		).length,
		mergedLast7Days: mergedIn(7, 0),
		mergedPrevious7Days: mergedIn(14, 7),
		notOpenToReader: items.filter((item) => !item.readable).length,
		people: kinds.filter((person) => person.kind === "PERSON").length,
		automation: kinds.filter((person) => person.kind !== "PERSON").length,
	};
}

export interface WorldPlaceNode {
	place: WorldPlace;
	reference: ProviderPlace;
	children: WorldPlaceNode[];
	itemCount: number;
	openCount: number;
	lastActivityAt?: Date;
}

/** The places of one tool, or of all, as a tree with the amount of work below each node. */
export function placeTree(world: World, tool?: Tool): WorldPlaceNode[] {
	const node = (place: WorldPlace): WorldPlaceNode => {
		const items = itemsIn(world, { placeId: place.id });
		return {
			place,
			reference: placeReference(place),
			children: world.places.filter((child) => child.parentId === place.id).map(node),
			itemCount: items.length,
			openCount: items.filter((item) => item.state === "OPEN").length,
			lastActivityAt: items[0]?.updatedAt,
		};
	};
	return world.places
		.filter((place) => place.parentId === undefined && (tool === undefined || place.tool === tool))
		.map(node);
}

export function teamInfo(world: World, place: WorldPlace): TeamInfo {
	const parent = place.parentId === undefined ? undefined : findPlace(world, place.parentId);
	const organization = world.places.find(
		(other) => other.kind === "scm.organization" && place.id.startsWith(`${other.id}@`),
	);
	const reference = placeReference(place);
	if (!isAvailableReference(reference)) {
		throw new Error("Cannot build a team from an unavailable place.");
	}
	return exampleTeam({
		id: world.places.indexOf(place) + 1,
		slug: place.name,
		description: place.description,
		hidden: false,
		labels: [],
		members: place.memberIds.map((personId) => userInfo(world, personId, place.tool)),
		membershipCount: place.memberIds.length,
		organization: organization?.name,
		parentId: parent?.kind === "scm.team" ? world.places.indexOf(parent) + 1 : undefined,
		privacy: place.isPrivate ? "SECRET" : "VISIBLE",
		reference,
		repoPermissionCount: place.repositoryIds.length,
		repositories: place.repositoryIds
			.map((id) => findPlace(world, id))
			.filter((entry) => entry.readable)
			.map((entry) => repositoryInfo(world, entry)),
	});
}

export function selectWorkspace(world: World) {
	const { items } = world;
	return {
		workspace: world.workspace,
		now: world.now,
		calendar: world.calendar,
		totals: totals(world, items),
		tools: TOOLS.map((tool) => ({
			tool,
			host: HOSTS[tool],
			places: placeTree(world, tool),
			itemCount: items.filter((item) => item.tool === tool).length,
		})),
		weeks: weeklyFlow(world),
		releases: releasesIn(world),
		milestones: milestonesIn(world),
		waitingForReview: waitingForReview(world),
		waitingForFirstAnswer: waitingForFirstAnswer(world),
		people: activityPeople(world),
		teams: world.places
			.filter((place) => place.kind === "scm.team" && place.readable)
			.map((place) => teamInfo(world, place)),
		/** Pull requests, merge requests and issues, most recently updated first. */
		work: items.filter((item) => item.kind.startsWith("scm.")).map((item) => workItem(world, item)),
		/** Readable work of every tool, most recently updated first. */
		activity: items.filter((item) => item.readable).map((item) => sourceActivity(world, item)),
	};
}

export function selectPlace(world: World, placeId: string) {
	const place = findPlace(world, placeId);
	const items = itemsIn(world, { placeId });
	const path: WorldPlace[] = [];
	for (
		let current: WorldPlace | undefined = place;
		current !== undefined;
		current = current.parentId === undefined ? undefined : findPlace(world, current.parentId)
	) {
		path.unshift(current);
	}
	return {
		place,
		reference: placeReference(place),
		/** From the top of the tool down to this place. */
		path: path.map((entry) => ({ place: entry, reference: placeReference(entry) })),
		children: placeTree(world, place.tool).flatMap(function find(node): WorldPlaceNode[] {
			return node.place.id === placeId ? node.children : node.children.flatMap(find);
		}),
		members: place.memberIds.map((personId) => userInfo(world, personId, place.tool)),
		totals: totals(world, items),
		weekly: teamTotals(world, placeId),
		weeks: weeklyFlow(world, { placeId }),
		releases: releasesIn(world, { placeId }),
		milestones: milestonesIn(world, { placeId }),
		waitingForReview: waitingForReview(world, { placeId }),
		waitingForFirstAnswer: waitingForFirstAnswer(world, { placeId }),
		repositories: place.repositoryIds
			.map((id) => findPlace(world, id))
			.map((entry) => ({ place: entry, reference: placeReference(entry) })),
		people: activityPeople(world, { placeId }),
		work: items.filter((item) => item.kind.startsWith("scm.")).map((item) => workItem(world, item)),
		activity: items.filter((item) => item.readable).map((item) => sourceActivity(world, item)),
	};
}

export function selectPerson(world: World, personId: number) {
	const person = findPerson(world, personId);
	const items = itemsIn(world, { personId });
	const scm = items.filter((item) => item.kind.startsWith("scm."));
	const open = scm.filter((item) => item.state === "OPEN");
	const list = (entries: WorldItem[]) => ({
		content: entries.map((item) => workItem(world, item)),
		hasMore: false,
	});
	return {
		person,
		/** One account in each tool where the person is. */
		accounts: TOOLS.filter((tool) => person.handles[tool] !== undefined).map((tool) => ({
			tool,
			user: userInfo(world, personId, tool),
		})),
		teams: world.places
			.filter((place) => place.memberIds.includes(personId))
			.map((place) => ({ place, reference: placeReference(place) })),
		away:
			person.away === undefined
				? undefined
				: {
						from: need(world.weekStarts[person.away[0]], "week"),
						to: need(
							world.weekStarts[Math.min(world.weekStarts.length - 1, person.away[1] + 1)],
							"week",
						),
					},
		detail: activityPersonDetail(world, personId),
		weeks: weeklyFlow(world, { personId }),
		waitingForReview: waitingForReview(world, { personId }),
		openWork: {
			viewerId: personId,
			pullRequests: list(
				open.filter((item) => item.kind === "scm.pull_request" && item.authorId === personId),
			),
			issues: list(
				open.filter(
					(item) =>
						item.kind === "scm.issue" &&
						(item.authorId === personId || item.assigneeIds.includes(personId)),
				),
			),
			reviewRequests: list(
				world.items.filter(
					(item) =>
						item.state === "OPEN" &&
						item.reviewers.some(
							(reviewer) => reviewer.personId === personId && reviewer.state === "REQUESTED",
						),
				),
			),
			teamReviewRequests: list(
				world.items.filter(
					(item) =>
						item.state === "OPEN" &&
						item.requestedTeamIds.some((teamId) =>
							findPlace(world, teamId).memberIds.includes(personId),
						),
				),
			),
		},
		activity: items.filter((item) => item.readable).map((item) => sourceActivity(world, item)),
	};
}

export function selectItem(world: World, itemId: string) {
	const item = findItem(world, itemId);
	return {
		item,
		reference: itemReference(world, item),
		/** Absent when the reader may not open the work in its tool. */
		detail: item.readable ? workDetail(world, item) : undefined,
		links: linksOf(world, item),
		/** What Hephaestus said about it, with the place of each open point. */
		practice: item.readable ? practiceReview(world, item) : undefined,
		place: selectPlace(world, item.placeId).path,
	};
}

const publicRepository = (place: WorldPlace) => ({
	key: place.id,
	reference: placeReference(place),
});

/** What any visitor sees: public repositories on GitHub and the people who work in them. */
export function selectPublicPage(world: World): {
	activity: PublicActivity;
	work: PublicActivityWork[];
	weeks: WorldWeek[];
	calendar: WorldMoment[];
	releases: ReturnType<typeof releasesIn>;
	goodFirstIssues: WorldWorkItem[];
} {
	const publicPlaces = world.places.filter(
		(place) =>
			place.tool === "GITHUB" &&
			place.kind === "scm.repository" &&
			place.readable &&
			!place.isPrivate,
	);
	const placeIds = new Set(publicPlaces.map((place) => place.id));
	const items = world.items.filter((item) => placeIds.has(item.placeId));
	const itemIds = new Set(items.map((item) => item.id));
	const events = scmEventsIn(world, { tool: "GITHUB" }).filter((event) =>
		itemIds.has(event.itemId),
	);
	const byPerson = new Map<number, WorldEvent[]>();
	for (const event of events) {
		if (event.actorId !== undefined) {
			byPerson.set(event.actorId, [...(byPerson.get(event.actorId) ?? []), event]);
		}
	}
	const people = world.people.filter(
		(person) => person.kind === "PERSON" && byPerson.has(person.id),
	);
	return {
		activity: {
			workspaceName: world.workspace.displayName,
			providerType: "GITHUB",
			allowSearchEngines: true,
			from: world.from,
			to: world.now,
			coverage: {
				totalRepositories: publicPlaces.length,
				completeRepositories: publicPlaces.length,
				since: world.from,
			},
			repositories: publicPlaces.map(publicRepository),
			highlights: {
				firstContributors: people
					.filter((person) => person.activeFrom > 0)
					.map((person) => need(person.handles.GITHUB, "login")),
			},
			people: people.map((person) => {
				const row = activityPerson(world, person, byPerson.get(person.id) ?? []);
				const { comments: _comments, ...counts } = row.counts;
				return {
					login: need(person.handles.GITHUB, "login"),
					reference: personReference(person, "GITHUB"),
					counts,
					firstContributionAt: row.firstContributionAt,
					weeks: row.weeks,
				};
			}),
		},
		work: items
			.filter((item) => item.kind.startsWith("scm."))
			.map((item) => ({
				id: item.id,
				lastOccurredAt: item.updatedAt,
				actions: toActions(tally(world, eventsOf(world, item.id)).actions),
				work: {
					isDraft: item.isDraft,
					state: item.scmState ?? "OPEN",
					type: item.kind === "scm.issue" ? "ISSUE" : "PULL_REQUEST",
					reference: itemReference(world, item),
					repository: publicRepository(findPlace(world, item.placeId)),
				},
			})),
		weeks: weeklyFlow(world, { tool: "GITHUB", readableOnly: true }),
		releases: world.releases
			.filter((release) => {
				const place = findPlace(world, release.placeId);
				return place.readable && !place.isPrivate;
			})
			.map((release) => releaseNotes(world, release)),
		goodFirstIssues: world.items
			.filter(
				(item) =>
					item.state === "OPEN" &&
					item.readable &&
					item.tool === "GITHUB" &&
					!findPlace(world, item.placeId).isPrivate &&
					item.labels.includes("good first issue"),
			)
			.map((item) => workItem(world, item)),
		calendar: world.calendar.filter(
			(moment) =>
				moment.kind === "release" || moment.kind === "holiday" || moment.kind === "newcomers",
		),
	};
}

export interface WorldRequest {
	item: WorldWorkItem;
	reviewer: UserInfo;
	requestedAt: Date;
	requestedBy?: UserInfo;
}

/** The review requests that nobody answered yet, the oldest first. */
export function waitingForReview(world: World, scope: WorldScope = {}): WorldRequest[] {
	const requests: WorldRequest[] = [];
	for (const item of itemsIn(world, { ...scope, personId: undefined }).filter(
		(entry) => entry.state === "OPEN" && entry.readable,
	)) {
		for (const reviewer of item.reviewers.filter(
			(entry) =>
				entry.state === "REQUESTED" &&
				(scope.personId === undefined || entry.personId === scope.personId),
		)) {
			requests.push({
				item: workItem(world, item),
				reviewer: userInfo(world, reviewer.personId, item.tool),
				requestedAt: reviewer.requestedAt,
				requestedBy:
					reviewer.requestedById === undefined
						? undefined
						: userInfo(world, reviewer.requestedById, item.tool),
			});
		}
	}
	requests.sort((first, second) => first.requestedAt.getTime() - second.requestedAt.getTime());
	return requests;
}

/** Open work of people from outside the organization that no person answered, the oldest first. */
export function waitingForFirstAnswer(world: World, scope: WorldScope = {}): WorldWorkItem[] {
	const outside = new Set(
		world.people.filter((person) => person.outside).map((person) => person.id),
	);
	const automated = new Set(
		world.people.filter((person) => person.kind !== "PERSON").map((person) => person.id),
	);
	const unanswered = (item: WorldItem) =>
		eventsOf(world, item.id).every(
			(event) =>
				event.actorId === undefined ||
				event.actorId === item.authorId ||
				automated.has(event.actorId),
		);
	const waiting = itemsIn(world, scope).filter(
		(item) =>
			item.state === "OPEN" &&
			item.readable &&
			item.kind.startsWith("scm.") &&
			item.authorId !== undefined &&
			outside.has(item.authorId) &&
			unanswered(item),
	);
	waiting.sort((first, second) => first.createdAt.getTime() - second.createdAt.getTime());
	return waiting.map((item) => workItem(world, item));
}

/** A release with what went in. */
export function releaseNotes(world: World, release: WorldRelease) {
	const place = findPlace(world, release.placeId);
	return {
		tag: release.tag,
		isPrerelease: release.isPrerelease,
		publishedAt: release.publishedAt,
		author:
			release.authorId === undefined ? undefined : userInfo(world, release.authorId, "GITHUB"),
		repository: repositoryInfo(world, place),
		url: `https://${HOSTS.GITHUB}/${place.path}/releases/tag/${release.tag}`,
		work: release.itemIds.map((id) => workItem(world, findItem(world, id))),
	};
}

export function releasesIn(world: World, scope: WorldScope = {}) {
	return world.releases
		.filter(
			(release) =>
				itemPlaceIn(scope, world, release.placeId) && findPlace(world, release.placeId).readable,
		)
		.map((release) => releaseNotes(world, release));
}

export function milestonesIn(world: World, scope: WorldScope = {}) {
	return world.milestones
		.filter((milestone) => itemPlaceIn(scope, world, milestone.placeId))
		.map((milestone) => ({
			...milestone,
			repository: repositoryInfo(world, findPlace(world, milestone.placeId)),
			open: world.items
				.filter(
					(item) =>
						item.placeId === milestone.placeId &&
						item.milestone === milestone.title &&
						item.state === "OPEN",
				)
				.map((item) => workItem(world, item)),
		}));
}

/** What happened since a moment, by what it was: the page of somebody who was away. */
export function since(world: World, moment: Date, scope: WorldScope = {}) {
	const items = itemsIn(world, { ...scope, readableOnly: true });
	const touched = items.filter((item) => item.updatedAt >= moment);
	const week = Math.floor((moment.getTime() - world.from.getTime()) / WEEK);
	return {
		since: moment,
		changes: touched.length,
		merged: touched
			.filter(
				(item) => item.state === "MERGED" && item.closedAt !== undefined && item.closedAt >= moment,
			)
			.map((item) => workItem(world, item)),
		releases: releasesIn(world, scope).filter((release) => release.publishedAt >= moment),
		newPeople: world.people
			.filter((person) => person.kind === "PERSON" && person.activeFrom > week)
			.map((person) => userInfo(world, person.id)),
		busyThreads: touched
			.filter((item) => item.kind === "chat.thread" && item.commentCount > 10)
			.map((item) => sourceActivity(world, item)),
		documentsChanged: touched
			.filter((item) => item.kind === "docs.document")
			.map((item) => sourceActivity(world, item)),
		/** The ids of the work that is new since the moment, for the mark on a row. */
		newItemIds: touched.filter((item) => item.createdAt >= moment).map((item) => item.id),
	};
}

const middle = (values: number[]) => {
	values.sort((first, second) => first - second);
	return values[Math.floor(values.length / 2)];
};

/** What a lead reads before the weekly meeting: the open work of a team, and this period against the one before. */
export function teamTotals(world: World, placeId: string, days = 7) {
	const items = itemsIn(world, { placeId, readableOnly: true }).filter(
		(item) => item.kind === "scm.pull_request",
	);
	const now = world.now.getTime();
	const open = items.filter((item) => item.state === "OPEN");
	const waiting = waitingForReview(world, { placeId });
	const ages = waiting.map((request) => (now - request.requestedAt.getTime()) / DAY);
	const within = (date: Date | undefined, from: number, to: number) =>
		date !== undefined && date.getTime() > now - from * DAY && date.getTime() <= now - to * DAY;
	const merged = items.filter((item) => item.state === "MERGED");
	return {
		days,
		open: open.length,
		drafts: open.filter((item) => item.isDraft).length,
		inReview: open.filter((item) => !item.isDraft && item.reviewers.length > 0).length,
		waiting: { count: waiting.length, oldestDays: Math.max(0, ...ages), medianDays: middle(ages) },
		merged: {
			now: merged.filter((item) => within(item.closedAt, days, 0)).length,
			before: merged.filter((item) => within(item.closedAt, 2 * days, days)).length,
		},
		opened: {
			now: items.filter((item) => within(item.createdAt, days, 0)).length,
			before: items.filter((item) => within(item.createdAt, 2 * days, days)).length,
		},
	};
}
