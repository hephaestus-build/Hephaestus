import { humansOn } from "./world-people";
import type { Random } from "./world-random";
import { addBoard } from "./world-tools";
import {
	DAY,
	HOUR,
	need,
	type WorldCast,
	type WorldItem,
	type WorldLinkKind,
	type WorldPerson,
	type WorldPicks,
	type WorldLinkTo,
} from "./world-types";
import {
	addChange,
	addIssue,
	type Draft,
	emit,
	type GitHubCast,
	newItem,
	placesOf,
	weekStart,
} from "./world-work";

export function link(
	source: WorldItem | undefined,
	kind: WorldLinkKind,
	target: WorldItem | undefined,
	spots: Pick<WorldLinkTo, "from" | "to"> = {},
): void {
	if (source !== undefined && target !== undefined && source !== target) {
		source.links.push({ kind, itemId: target.id, ...spots });
	}
}

export interface Scene {
	draft: Draft;
	random: Random;
	cast: GitHubCast;
	core: string;
	maintainer: WorldPerson;
	/** Maintainers and core people in Slack and Outline. */
	voices: WorldPerson[];
}

/** Published documents that many people wrote together. */
export function addSharedDocument(
	scene: Scene,
	collection: string,
	title: string,
	at: number,
	size: { revisions: number; comments: number },
): WorldItem {
	const { draft, random, maintainer, voices } = scene;
	const placeId = draft.places.byId.has(collection)
		? collection
		: need(placesOf(draft, "OUTLINE", "docs.collection")[0], "collection").id;
	const item = newItem(draft, {
		tool: "OUTLINE",
		kind: "outline.document",
		placeId,
		title,
		at,
		authorId: maintainer.id,
		state: "PUBLISHED",
	});
	emit(draft, item, "CREATED", at, maintainer.id);
	for (let revision = 0; revision < size.revisions; revision += 1) {
		emit(draft, item, "REVISED", at + random.next() * 6 * DAY, random.pick(voices).id);
	}
	emit(draft, item, "PUBLISHED", at + 6 * DAY, maintainer.id);
	for (let comment = 0; comment < size.comments; comment += 1) {
		emit(draft, item, "COMMENTED", at + random.next() * 8 * DAY, random.pick(voices).id);
	}
	item.commits = size.revisions;
	item.commentCount = size.comments;
	return item;
}

/** The pull request that a page breaks on first: 23 days open, six reviewers, hundreds of files. */
function addHugePullRequest(scene: Scene): WorldItem {
	const huge = addChange(scene.draft, scene.random, {
		tool: "GITHUB",
		placeId: scene.core,
		author: scene.maintainer,
		at: weekStart(scene.draft, 11) + 2 * DAY + 10 * HOUR,
		title: "feat(ingest): one retention policy for readings, batches and exports",
		reviewerPool: scene.cast.reviewers,
		fate: "merged",
		hoursOpen: 23 * 24,
		rounds: 9,
		reviewers: 6,
		lines: 27_720,
	});
	huge.changedFiles = 212;
	huge.commits = 96;
	huge.checks = "SUCCESS";
	huge.checkRunCount = 34;
	huge.labels = [
		"enhancement",
		"ingest",
		"release: 3.0",
		"priority: high",
		"ready for review",
		"documentation",
		"ui",
		"component: tide prediction service",
		"blocked",
	];
	return huge;
}

/** A newcomer's first change asks the one reviewer who is away. Nobody else looks. */
function addWaitingPullRequest(scene: Scene, away: WorldPerson): WorldItem {
	const newcomer =
		scene.draft.people.find((person) => person.role === "newcomer") ?? scene.maintainer;
	const waiting = addChange(scene.draft, scene.random, {
		tool: "GITHUB",
		placeId: scene.core,
		author: newcomer,
		at: weekStart(scene.draft, 8) + DAY + 15 * HOUR,
		title: "Add a dry-run flag to the importer",
		reviewerPool: [],
		fate: "open",
	});
	waiting.isDraft = false;
	waiting.reviewers = [
		{
			personId: away.id,
			state: "REQUESTED",
			requestedAt: new Date(waiting.createdAt.getTime() + 20 * 60_000),
			requestedById: newcomer.id,
		},
	];
	waiting.reviewDecision = "REVIEW_REQUIRED";
	return waiting;
}

interface Incident {
	thread: WorldItem;
	postmortem: WorldItem;
}

/** The outage of week 23: a long thread, an issue, three fast fixes, a postmortem and its board. */
function addIncident(scene: Scene): Incident {
	const { draft, random, cast, core, maintainer, voices } = scene;
	const at = weekStart(draft, 23) + DAY + 6 * HOUR + 12 * 60_000;
	const channel = draft.places.byId.has("sl:incidents")
		? "sl:incidents"
		: need(placesOf(draft, "SLACK", "chat.channel")[0], "channel").id;
	const reporter = draft.bots.ci ?? maintainer;
	const thread = newItem(draft, {
		tool: "SLACK",
		kind: "slack.thread",
		placeId: channel,
		title: "Ingest is down: readings queue up since 06:05 UTC",
		at,
		authorId: reporter.id,
		state: "ACTIVE",
		hasBody: false,
	});
	emit(draft, thread, "CREATED", at, reporter.id);
	thread.commentCount = 58;
	for (let reply = 0; reply < thread.commentCount; reply += 1) {
		emit(
			draft,
			thread,
			"REPLIED",
			at + random.next() * (reply < 50 ? 9 * HOUR : 4 * DAY),
			random.pick(voices).id,
		);
	}
	const issue = addIssue(draft, random, {
		tool: "GITHUB",
		placeId: core,
		title: "Ingest stops when the batch table reaches the partition limit",
		at: at + 40 * 60_000,
		author: maintainer,
		pool: cast.reviewers,
	});
	issue.labels = ["bug", "priority: high", "ingest", "🔥 hotfix"];
	const titles = [
		"fix(ingest): create the next partition before the batch table is full",
		"fix(ingest): alert when fewer than two partitions are left",
		'Revert "perf(ingest): larger batches"',
	];
	for (const [index, title] of titles.entries()) {
		const fix = addChange(draft, random, {
			tool: "GITHUB",
			placeId: core,
			author: random.pick(cast.reviewers),
			at: at + (2 + index * 3) * HOUR,
			title,
			reviewerPool: cast.reviewers,
			fate: "merged",
			hoursOpen: 1 + index * 2,
			rounds: 1,
			reviewers: 1,
			lines: 40 + index * 60,
		});
		fix.labels = ["bug", "🔥 hotfix"];
		link(fix, "CLOSES", issue);
		link(fix, "DISCUSSED_IN", thread);
	}
	const postmortem = addSharedDocument(
		scene,
		"ol:engineering/runbooks/postmortems",
		"Postmortem: readings lost during the ingest outage",
		at + 2 * DAY,
		{ revisions: 31, comments: 14 },
	);
	link(issue, "DISCUSSED_IN", thread);
	link(issue, "DESCRIBED_IN", postmortem);
	link(postmortem, "MENTIONS", thread);
	link(postmortem, "PLANNED_ON", addBoard(draft, random, 23, "Incident timeline"));
	return { thread, postmortem };
}

interface Release {
	checklist: WorldItem;
	retro: WorldItem;
}

/** Release 3.0.0: a tracking issue, a checklist, the pull request of the release bot, a retro board. */
function addRelease(scene: Scene, huge: WorldItem): Release {
	const { draft, random, cast, core, maintainer } = scene;
	const checklist = addSharedDocument(
		scene,
		"ol:releases",
		"Release 3.0 checklist",
		weekStart(draft, 13) + 9 * HOUR,
		{ revisions: 44, comments: 9 },
	);
	const tracking = addIssue(draft, random, {
		tool: "GITHUB",
		placeId: core,
		title: "Tracking: release 3.0.0",
		at: weekStart(draft, 12) + 11 * HOUR,
		author: maintainer,
		pool: cast.reviewers,
	});
	tracking.labels = ["release: 3.0"];
	const change = addChange(draft, random, {
		tool: "GITHUB",
		placeId: core,
		author: draft.bots.release ?? maintainer,
		at: weekStart(draft, 15) + 2 * DAY + 13 * HOUR,
		title: "chore(release): 3.0.0",
		reviewerPool: cast.maintainers,
		fate: "merged",
		hoursOpen: 5,
		rounds: 1,
		reviewers: 2,
		lines: 312,
	});
	const retro = addBoard(draft, random, 15, "Release 3.0 retro");
	link(tracking, "DESCRIBED_IN", checklist);
	link(change, "CLOSES", tracking);
	link(checklist, "PLANNED_ON", retro);
	link(huge, "MENTIONS", tracking);
	return { checklist, retro };
}

function longestTitle(items: readonly WorldItem[], fallback: WorldItem): WorldItem {
	let longest = fallback;
	for (const item of items) {
		if (item.title.length > longest.title.length) {
			longest = item;
		}
	}
	return longest;
}

type StoryPicks = Pick<
	WorldPicks,
	"hugePullRequest" | "incidentThread" | "releaseChecklist" | "retroBoard" | "longestTitle"
>;

export function sceneOf(draft: Draft, cast: GitHubCast): Scene {
	const maintainer = need(
		draft.people.find((person) => person.role === "maintainer"),
		"maintainer",
	);
	return {
		draft,
		random: draft.root.fork("stories"),
		cast,
		core: need(cast.repositories[0], "repository").id,
		maintainer,
		voices: humansOn(draft.people, "SLACK").filter(
			(person) => person.role === "maintainer" || person.role === "core",
		),
	};
}

/** The pieces of work that a story asks for by name, with their links across the tools. */
export function addStories(scene: Scene, away: WorldPerson): StoryPicks {
	const { draft } = scene;
	const huge = addHugePullRequest(scene);
	addWaitingPullRequest(scene, away);
	const incident = addIncident(scene);
	const release = addRelease(scene, huge);
	return {
		hugePullRequest: huge.id,
		incidentThread: incident.thread.id,
		releaseChecklist: release.checklist.id,
		retroBoard: release.retro.id,
		longestTitle: longestTitle(draft.items, huge).id,
	};
}

/** Links that work makes by itself: a change closes an issue, a thread names a change. */
export function addLinks(draft: Draft): void {
	const random = draft.root.fork("links");
	const issuesOf = new Map<string, WorldItem[]>();
	for (const item of draft.items) {
		if (item.kind === "github.issue") {
			issuesOf.set(item.placeId, [...(issuesOf.get(item.placeId) ?? []), item]);
		}
	}
	const changes = draft.items.filter(
		(item) =>
			item.kind === "github.pull_request" &&
			item.tool === "GITHUB" &&
			item.createdAt.getTime() >= draft.from,
	);
	const near = (item: WorldItem) =>
		changes.filter(
			(change) => Math.abs(change.createdAt.getTime() - item.createdAt.getTime()) < 3 * DAY,
		);
	const targets: Record<string, (item: WorldItem) => WorldItem[]> = {
		// Students close an issue with a third of their merge requests; on GitHub it is one in twenty.
		"github.pull_request": (item) =>
			random.chance(item.tool === "GITLAB" ? 0.35 : 0.06)
				? (issuesOf.get(item.placeId) ?? []).filter((issue) => issue.createdAt < item.createdAt)
				: [],
		"slack.thread": (item) => (random.chance(0.1) ? near(item) : []),
		"outline.document": (item) => (item.title.startsWith("RFC") ? changes : []),
	};
	const kinds: Record<string, WorldLinkKind> = { "github.pull_request": "CLOSES" };
	for (const item of draft.items) {
		const found = item.links.length === 0 ? (targets[item.kind]?.(item) ?? []) : [];
		if (found.length > 0) {
			link(item, kinds[item.kind] ?? "MENTIONS", random.pick(found));
		}
	}
}

/** The people that a story asks for by what they are. */
export function castOf(draft: Draft, mondayReader: WorldPerson, outsider: WorldPerson): WorldCast {
	const maintainer = need(
		draft.people.find((person) => person.role === "maintainer"),
		"maintainer",
	);
	return {
		maintainer: maintainer.id,
		reviewBot: draft.bots.review.id,
		student: (draft.people.find((person) => person.role === "student") ?? maintainer).id,
		mondayReader: mondayReader.id,
		outsider: outsider.id,
	};
}
