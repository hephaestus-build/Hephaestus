import { describe, expect, it } from "vitest";

import type { WorkFile } from "@/api/types.gen";
import {
	zAdmittedWorkDetail,
	zPerson,
	zPlaces,
	zSourceActivity,
	zTeamInfo,
	zWorkItem,
} from "@/api/zod.gen";
import { toWire } from "@/test/to-wire";

import {
	activityPeople,
	releasesIn,
	personReference,
	teamTotals,
	since,
	waitingForFirstAnswer,
	waitingForReview,
	selectItem,
	selectPerson,
	selectPlace,
	selectWorkspace,
	sourceActivity,
	workDetail,
	workItem,
} from "./world-api";
import { buildWorld, WORLD_NOW, type World, type WorldItem } from "./world-model";
import { selectPeople } from "./world-people-api";
import { practiceReview } from "./world-practice";
import { seenBy, viewersOf } from "./world-viewer";

const normal = buildWorld();
const small = buildWorld({ size: "small" });
const large = buildWorld({ size: "large" });

const shapeOf = (world: World) => ({
	people: world.people.filter((person) => person.role !== "student").length,
	repositories: world.places.filter(
		(place) => place.tool === "GITHUB" && place.kind === "scm.repository",
	).length,
	organizations: world.places.filter((place) => place.kind === "scm.organization").length,
	courseTeams: world.places.filter((place) => place.parentId === "gl:course/ws26/teams").length,
	weeks: world.weekStarts.length,
});
const kindsOf = (world: World) => new Set<string>(world.items.map((item) => item.kind));
const count = <T>(values: readonly T[], test: (value: T) => boolean) => values.filter(test).length;
const contributions = (world: World, placeId?: string) => {
	let sum = 0;
	for (const row of activityPeople(world, { placeId }).people) {
		sum += row.counts.contributions;
	}
	return sum;
};
/** The work whose links, reviewers or author point to something that the world does not hold. */
const looseEnds = (world: World) => {
	const places = new Set(world.places.map((place) => place.id));
	const people = new Set<number | undefined>([
		undefined,
		...world.people.map((person) => person.id),
	]);
	const items = new Set(world.items.map((item) => item.id));
	const loose = (item: WorldItem) =>
		!places.has(item.placeId) ||
		!people.has(item.authorId) ||
		item.updatedAt > WORLD_NOW ||
		item.updatedAt < item.createdAt ||
		item.links.some((link) => !items.has(link.itemId)) ||
		item.reviewers.some(
			(reviewer) => !people.has(reviewer.personId) || reviewer.personId === item.authorId,
		);
	return {
		items: world.items.filter(loose).map((item) => item.id),
		events: count(
			world.events,
			(event) => !items.has(event.itemId) || !people.has(event.actorId) || event.at > WORLD_NOW,
		),
		duplicates: world.items.length - items.size,
	};
};
/** The picks that name work. Two picks name a place. */
const pickedItems = (world: World) => {
	const picked = new Set<string>(Object.values({ ...world.picks }));
	return world.items.filter((item) => picked.has(item.id));
};
const DAY = 24 * 3_600_000;
const mergedLately = (world: World, placeId: string) =>
	count(
		world.items,
		(item) =>
			item.placeId === placeId &&
			item.closedAt !== undefined &&
			item.state === "MERGED" &&
			item.closedAt.getTime() > WORLD_NOW.getTime() - 14 * DAY,
	);
const toolsOfDecision = (world: World) => {
	const seen = new Set<string>([world.picks.decisionThread]);
	const queue = [world.picks.decisionThread];
	for (const id of queue) {
		for (const link of selectItem(world, id).links.filter((entry) => !seen.has(entry.item.id))) {
			seen.add(link.item.id);
			queue.push(link.item.id);
		}
	}
	return {
		tools: new Set([...seen].map((id) => selectItem(world, id).item.tool)),
		reachesDocument: seen.has(world.picks.decisionDocument),
	};
};
/** The place keys of accounts that name no place of the same answer. */
const unknownPlaceKeys = (world: World) => {
	const { places, people } = selectPeople(world);
	const keys = new Set(places.places.map((place) => place.key));
	return people
		.flatMap((person) => person.accounts)
		.flatMap((account) => account.places)
		.filter((place) => !keys.has(place.placeKey)).length;
};
const decisionText = (world: World) =>
	workDetail(world, selectItem(world, world.picks.decisionDocument).item).outline?.text;
/** The Monday chain, read the way a page reads it: each step lands on a part that the detail of the target holds. */
const mondayChain = (world: World) => {
	const { picks } = world;
	const step = (from: string, to: string) =>
		selectItem(world, from).links.find((link) => link.item.id === to);
	const closes = step(picks.mondayPullRequest, picks.mondayIssue);
	const discussed = step(picks.mondayIssue, picks.mondayThread);
	const described = step(picks.mondayThread, picks.mondayPassage);
	const issue = selectItem(world, picks.mondayIssue).detail?.github;
	const thread = selectItem(world, picks.mondayThread).detail?.discussion;
	const document = selectItem(world, picks.mondayPassage).detail?.outline;
	return {
		kinds: [closes?.kind, discussed?.kind, described?.kind],
		description: selectItem(world, picks.mondayPullRequest).detail?.github?.body?.startsWith(
			closes?.here?.text ?? "none",
		),
		issueComment: issue?.discussions.threads.some((entry) => entry.id === closes?.there?.id),
		message: thread?.messages.find((message) => message.ts === discussed?.there?.id)?.text,
		named: discussed?.there?.text,
		passage: document?.text?.includes(described?.there?.text ?? "none"),
		decided: thread?.messages.some((message) => message.text.startsWith("Decision then:")),
		back: selectItem(world, picks.mondayIssue).links.some(
			(link) => link.kind === "LINKED_FROM" && link.here?.part === "COMMENT",
		),
	};
};
const lineAt = (
	files: WorkFile[] | undefined,
	path: string | undefined,
	line: number | undefined,
) =>
	files
		?.find((file) => file.path === path)
		?.lines.find((entry) => entry.newLine === line)
		?.text.trim();
/** The open point of the Monday pull request: where it is, since which commit, and the code on its line. */
const mondayPoint = (world: World) => {
	const { practice, commits, detail, changesAt } = selectItem(world, world.picks.mondayPullRequest);
	const point = practice?.points[0];
	const before = changesAt(commits[1]?.sha ?? "")?.files;
	return {
		points: practice?.points.length,
		commits: commits.map((commit) => commit.message.length > 10),
		versions: practice?.versions,
		firstSeen: point?.firstSeenSha === commits[1]?.sha,
		stillIn: point?.stillInSha === commits[2]?.sha,
		head: detail?.github?.headSha === commits[2]?.sha,
		movedFrom: point?.movedFrom?.line,
		movedIn: point?.movedFrom?.sha === commits[1]?.sha,
		code: lineAt(detail?.github?.changes?.files, point?.path, point?.line),
		codeBefore: lineAt(before, point?.path, point?.movedFrom?.line),
	};
};
/** The thread of the tool on that line, and the files of the change. */
const mondayCode = (world: World) => {
	const { practice, commits, detail } = selectItem(world, world.picks.mondayPullRequest);
	const changes = detail?.github;
	const thread = changes?.discussions.threads.find(
		(entry) => entry.id === practice?.points[0]?.threadId,
	);
	return {
		anchor: [
			thread?.anchor?.original,
			thread?.anchor?.line,
			thread?.anchor?.sha === commits[1]?.sha,
		],
		asked: thread?.comments[0]?.body.includes("twice in one batch"),
		files: changes?.changes?.files.map((file) => file.path),
		sums: changes?.additions === sumOf(changes?.changes?.files),
		side: [
			changes?.work.reviewers?.some((reviewer) => reviewer.state === "REQUESTED"),
			changes?.labels.length,
			changes?.checkRuns?.runs.length,
			changes?.checkRuns?.sha === commits[2]?.sha,
			detail?.relations.map((relation) => relation.kind),
		],
		second: selectItem(world, world.picks.mondaySecondPullRequest).practice,
	};
};
const sumOf = (files: WorkFile[] | undefined) => {
	let sum = 0;
	for (const file of files ?? []) {
		sum += file.additions ?? 0;
	}
	return sum;
};
/** The threads, of any tool, in which one text comes twice. */
const repeats = (texts: string[]) => new Set(texts).size < texts.length;
const repeatingThreads = (world: World) =>
	world.items
		.filter((item) => item.readable)
		.map((item) => workDetail(world, item))
		.filter(
			(detail) =>
				repeats(detail.discussion?.messages.map((message) => message.text) ?? []) ||
				repeats(detail.outline?.comments.map((comment) => comment.body) ?? []) ||
				(detail.github ?? detail.gitlab)?.discussions.threads.some((thread) =>
					repeats(thread.comments.map((comment) => comment.body)),
				) === true,
		).length;
const faces = (world: World) => {
	const urls = world.people.map((person) => personReference(person).avatarUrl);
	const drawn = urls.filter((url) => url?.startsWith("data:image/svg+xml,") === true);
	return {
		without: count(urls, (url) => url === undefined),
		drawn: drawn.length,
		different: new Set(drawn).size,
	};
};
const withFiles = (world: World) =>
	count(
		world.items,
		(item) => item.readable && (workDetail(world, item).github?.changes?.files.length ?? 0) > 0,
	);
const mondayRequests = (world: World) =>
	waitingForReview(world, { personId: world.cast.mondayReader }).map((request) => ({
		id: request.item.reference.availability === "UNAVAILABLE" ? "" : String(request.item.id),
		hours: Math.round((WORLD_NOW.getTime() - request.requestedAt.getTime()) / 3_600_000),
		asked: request.requestedBy !== undefined,
	}));
const lastVisit = (world: World) => world.visits.at(-1) ?? WORLD_NOW;
const openThingsOf = (world: World, personId: number, placeId: string) =>
	count(
		selectPlace(world, placeId).work,
		(item) => item.state === "OPEN" && item.author?.id === personId,
	);
const undeclaredKinds = (world: World) => {
	const { places } = selectPeople(world);
	const declared = new Set(
		places.tools.flatMap((tool) => tool.placeKinds.map((kind) => `${tool.provider}:${kind.code}`)),
	);
	return places.places.filter(
		(place) =>
			place.reference.origin.provider !== "FIGMA" &&
			!declared.has(`${place.reference.origin.provider}:${place.kind ?? ""}`),
	).length;
};
const personalFor = (world: World, itemId: string, readerId?: number) =>
	practiceReview(world, selectItem(world, itemId).item, readerId)?.personalResultIds.length;
const authorOf = (world: World, itemId: string) => selectItem(world, itemId).item.authorId;
const visitor = seenBy(normal, viewersOf(normal).visitor);
const admin = seenBy(normal, viewersOf(normal).admin);
/** What the page of one viewer shows, with the numbers next to the lists they count. */
const pageOf = (world: World) => {
	const page = selectWorkspace(world);
	const named = new Set(world.people.map((person) => person.id));
	return {
		tools: page.tools.map((tool) => tool.tool),
		work: page.work.length,
		counted: count(world.items, (item) => item.kind.startsWith("scm.")),
		unnamed: count(page.work, (item) => item.author === undefined),
		strangers: count(
			world.items,
			(item) =>
				(item.authorId !== undefined && !named.has(item.authorId)) ||
				item.reviewers.some((reviewer) => !named.has(reviewer.personId)),
		),
		people: world.people.length,
		rows: page.people.people.length,
		visits: page.visits.length,
		waiting: page.waitingForReview.length,
		releases: page.releases.length,
		goodFirstIssues: page.goodFirstIssues.length,
		reviewed: count(world.items, (item) => practiceReview(world, item) !== undefined),
		members: count(selectPeople(world).people, (person) => person.member !== undefined),
		otherAccountTools: [
			...new Set(
				selectPeople(world).people.flatMap((person) =>
					person.accounts.map((account) => account.reference.origin.provider),
				),
			),
		].filter((tool) => tool !== "GITHUB" && tool !== "GITLAB"),
		grants: count(
			selectPeople(world).people.flatMap((person) => person.accounts),
			(account) => account.places.length > 0,
		),
		privatePlaces: count(world.places, (place) => place.isPrivate || place.kind === "scm.team"),
	};
};
const forYou = (world: World) =>
	world.viewer.kind === "VISITOR"
		? []
		: waitingForReview(world, { personId: world.viewer.personId }).map(
				(request) => request.item.id,
			);
const openPoints = (world: World, itemId: string) =>
	practiceReview(world, selectItem(world, itemId).item)?.points.length;
const reviewed = (world: World) =>
	count(world.items, (item) => practiceReview(world, item) !== undefined);
const inOneToolOnly = (world: World) =>
	count(
		world.people,
		(person) => person.kind === "PERSON" && Object.keys(person.handles).length === 1,
	);
const crossesTools = (world: World) =>
	count(world.items, (item) =>
		item.links.some((link) => selectItem(world, link.itemId).item.tool !== item.tool),
	);
const hostsOf = (world: World) => {
	const text = JSON.stringify(
		toWire([
			selectWorkspace(world),
			pickedItems(world).map((item) => selectItem(world, item.id)),
			selectPeople(world),
		]),
	);
	return [
		...new Set(
			[...text.matchAll(/https:\/\/(?<host>[a-z0-9.-]+)/gu)].map(
				(match) => match.groups?.host ?? "",
			),
		),
	];
};

describe("the story world", () => {
	it("is the same world for the same seed, size and clock", () => {
		expect(JSON.stringify(buildWorld())).toBe(JSON.stringify(normal));
		expect(JSON.stringify(selectWorkspace(buildWorld()).weeks)).toBe(
			JSON.stringify(selectWorkspace(normal).weeks),
		);
	});

	it("is another world for another seed", () => {
		expect(JSON.stringify(buildWorld({ seed: 7 }).items)).not.toBe(JSON.stringify(normal.items));
	});

	it("has the project that the pages are judged with", () => {
		expect(shapeOf(normal)).toStrictEqual({
			people: 45,
			repositories: 14,
			organizations: 2,
			courseTeams: 12,
			weeks: 26,
		});
		expect(normal.items.length).toBeGreaterThan(600);
		expect(normal.items.length).toBeLessThan(1500);
		expect(kindsOf(normal)).toStrictEqual(
			new Set(["chat.thread", "design.board", "docs.document", "scm.issue", "scm.pull_request"]),
		);
	});

	it("comes in three sizes", () => {
		expect(small.items.length).toBeLessThan(250);
		expect(shapeOf(small).people).toBeLessThan(12);
		expect(large.items.length).toBeGreaterThan(4 * normal.items.length);
	});

	it.each([
		["small", small],
		["normal", normal],
		["large", large],
	])("holds together in the %s size", (_size, world) => {
		expect(looseEnds(world)).toStrictEqual({ items: [], events: 0, duplicates: 0 });
	});

	it("carries the hard cases", () => {
		const { items, people, cast, picks } = normal;
		expect(count(items, (item) => item.authorId === undefined)).toBeGreaterThan(0);
		expect(count(items, (item) => !item.readable)).toBeGreaterThan(0);
		expect(count(items, (item) => item.title.length > 250)).toBeGreaterThan(0);
		expect(count(items, (item) => item.title.length < 4)).toBeGreaterThan(0);
		expect(crossesTools(normal)).toBeGreaterThan(5);
		expect(count(people, (person) => person.name === undefined)).toBeGreaterThan(0);
		expect(count(people, (person) => !person.hasAvatar)).toBeGreaterThan(0);
		expect(inOneToolOnly(normal)).toBeGreaterThan(0);
		expect(selectItem(normal, picks.closedToReader)).toMatchObject({
			detail: undefined,
			reference: { availability: "UNAVAILABLE" },
		});
		expect(selectItem(normal, picks.hugePullRequest).item.reviewCount).toBeGreaterThan(20);
		expect(selectPerson(normal, cast.away).away).toBeDefined();
		expect(selectPerson(normal, cast.away).openWork.reviewRequests.content.length).toBeGreaterThan(
			0,
		);
	});

	it("can tell each journey", () => {
		const { cast, picks } = normal;
		expect(waitingForReview(normal, { personId: cast.busyReviewer }).length).toBeGreaterThanOrEqual(
			10,
		);
		expect(waitingForReview(normal, { personId: cast.mondayReader })).toHaveLength(2);
		expect(openPoints(normal, picks.feedbackPullRequest)).toBe(1);
		expect(reviewed(normal)).toBeGreaterThan(50);
		expect(waitingForReview(normal, { placeId: picks.weeklyTeam }).length).toBeGreaterThan(0);
		expect(waitingForFirstAnswer(normal).map((item) => item.id)).toContain(
			selectItem(normal, picks.firstAnswerWaiting).item.sequence,
		);
		expect(mergedLately(normal, picks.quietTeam)).toBe(0);
		expect(waitingForReview(normal, { placeId: picks.quietTeam }).length).toBeGreaterThan(0);
		expect(toolsOfDecision(normal)).toStrictEqual({
			tools: new Set(["SLACK", "GITHUB", "OUTLINE"]),
			reachesDocument: true,
		});
		expect(releasesIn(normal).map((release) => release.tag)).toContain("v3.0.0");
		expect(since(normal, new Date(WORLD_NOW.getTime() - 21 * DAY)).releases.length).toBeGreaterThan(
			0,
		);
		expect(selectWorkspace(normal).milestones.length).toBeGreaterThan(2);
		expect(decisionText(normal)).toContain("## Decision");
	});

	it("tells Monday morning down and across", () => {
		const { picks } = normal;
		expect(normal.visits).toHaveLength(5);
		expect(lastVisit(normal).toISOString()).toBe("2027-02-05T17:40:00.000Z");
		expect(since(normal, lastVisit(normal)).changes).toBeGreaterThan(10);
		expect(mondayRequests(normal)).toStrictEqual([
			{ id: selectItem(normal, picks.mondayPullRequest).item.id, hours: 64, asked: true },
			{ id: selectItem(normal, picks.mondaySecondPullRequest).item.id, hours: 10, asked: true },
		]);
		const chain = mondayChain(normal);
		expect(chain).toMatchObject({
			kinds: ["CLOSES", "DISCUSSED_IN", "DESCRIBED_IN"],
			description: true,
			issueComment: true,
			passage: true,
			back: true,
		});
		expect(chain.message).toBe(chain.named);
		expect(mondayPoint(normal)).toStrictEqual({
			points: 1,
			commits: [true, true, true],
			versions: undefined,
			firstSeen: true,
			stillIn: true,
			head: true,
			movedFrom: 44,
			movedIn: true,
			code: "if key in seen:",
			codeBefore: "if key in seen:",
		});
		expect(mondayCode(normal)).toStrictEqual({
			anchor: [true, 44, true],
			asked: true,
			files: ["src/ingest/batch_writer.py", "tests/ingest/test_batch_writer.py", "CHANGELOG.md"],
			sums: true,
			side: [true, 2, 6, true, ["CLOSES"]],
			second: undefined,
		});
		expect(chain.decided).toBe(true);
		// The same work with and without the result that only its author reads.
		expect(personalFor(normal, picks.mondayPullRequest)).toBe(0);
		expect(
			personalFor(normal, picks.mondayPullRequest, authorOf(normal, picks.mondayPullRequest)),
		).toBe(1);
		expect(personalFor(normal, picks.feedbackPullRequest)).toBe(1);
		expect(personalFor(normal, picks.feedbackPullRequest, normal.cast.maintainer)).toBe(0);
		expect(mondayChain(small).kinds).toStrictEqual(["CLOSES", "DISCUSSED_IN", "DESCRIBED_IN"]);
	});

	it("reads like real work: code, talk and faces", () => {
		expect(repeatingThreads(normal)).toBe(0);
		expect(withFiles(normal)).toBeGreaterThan(400);
		const seen = faces(normal);
		expect(seen.without).toBe(30);
		expect(seen.drawn).toBe(normal.people.length - 30);
		expect(seen.different).toBeGreaterThan(40);
	});

	it("gives the lead a team before the weekly meeting", () => {
		const { cast, picks } = normal;
		const weekly = teamTotals(normal, picks.weeklyTeam);
		expect(weekly.waiting.count).toBeGreaterThan(0);
		expect(weekly.waiting.oldestDays).toBeGreaterThan(7);
		expect(weekly.open).toBeGreaterThanOrEqual(weekly.inReview + weekly.drafts);
		expect(openThingsOf(normal, cast.weeklyMember, picks.weeklyTeam)).toBeGreaterThanOrEqual(3);
		expect(selectPlace(normal, picks.weeklyTeam).repositories.length).toBeGreaterThan(0);
		expect(selectPlace(normal, picks.weeklyTeam).members.map((member) => member.id)).toContain(
			cast.weeklyLead,
		);
	});

	it("shows a visitor the same page with less", () => {
		const member = pageOf(normal);
		const guest = pageOf(visitor);
		expect(guest.tools).toStrictEqual(["GITHUB", "GITLAB"]);
		expect(member.tools).toHaveLength(5);
		expect(guest.work).toBe(guest.counted);
		expect(guest.work).toBeGreaterThan(300);
		expect(guest.work).toBeLessThan(member.work);
		expect(guest.unnamed).toBeGreaterThan(member.unnamed);
		expect(guest).toMatchObject({
			strangers: 0,
			visits: 0,
			reviewed: 0,
			members: 0,
			privatePlaces: 0,
			grants: 0,
		});
		expect(guest.otherAccountTools).toStrictEqual([]);
		expect(member.otherAccountTools).toHaveLength(3);
		expect(member.grants).toBeGreaterThan(50);
		expect(guest.people).toBeLessThan(member.people / 2);
		expect(guest.rows).toBeLessThanOrEqual(guest.people);
		expect(guest.releases).toBeGreaterThan(5);
		expect(guest.goodFirstIssues).toBeGreaterThan(0);
		expect(guest.waiting).toBeLessThan(member.waiting);
		expect(forYou(visitor)).toStrictEqual([]);
		expect(teamTotals(visitor, "gh:a").open).toBeGreaterThan(0);
		expect(since(visitor, new Date(WORLD_NOW.getTime() - 21 * DAY)).busyThreads).toStrictEqual([]);
	});

	it("shows an admin the same work as a member, for another person", () => {
		expect(pageOf(admin)).toStrictEqual(pageOf(normal));
		expect(forYou(admin)).not.toStrictEqual(forYou(normal));
		expect(forYou(normal)).toHaveLength(2);
	});

	it("gives places and people with the same keys", () => {
		expect(undeclaredKinds(normal)).toBe(0);
		expect(unknownPlaceKeys(normal)).toBe(0);
		expect(unknownPlaceKeys(small)).toBe(0);
		const { places, people } = selectPeople(normal);
		expect(places.places.length).toBeGreaterThan(50);
		expect(count(people, (person) => person.member === undefined)).toBeGreaterThan(5);
		expect(
			count(people, (person) =>
				person.accounts.some((account) =>
					account.places.some((place) => place.origin === "INVITED"),
				),
			),
		).toBe(2);
	});

	it("has a winter break and a feature freeze", () => {
		const opened = selectWorkspace(normal).weeks.map((week) => week.opened);
		expect(opened.at(20)).toBeLessThan(Number(opened.at(14)) / 4);
	});

	it("uses no real address", () => {
		expect(hostsOf(small).filter((host) => !/\.example(?:\.edu)?$/u.test(host))).toStrictEqual([]);
		expect(hostsOf(small).length).toBeGreaterThan(2);
	});

	it.each([
		["small", small],
		["normal", normal],
	])("gives the reads of the API in their generated shape, in the %s size", (_size, world) => {
		const work = world.items
			.filter((item) => item.kind.startsWith("scm."))
			.map((item) => toWire(workItem(world, item)));
		const activity = world.items
			.filter((item) => item.readable)
			.map((item) => toWire(sourceActivity(world, item)));
		const details = pickedItems(world)
			.filter((item) => item.readable)
			.map((item) => toWire(workDetail(world, item)));
		const { places, people } = selectPeople(world);
		expect(zPlaces.safeParse(toWire(places)).error).toBeUndefined();
		expect(zPerson.array().safeParse(toWire(people)).error).toBeUndefined();
		expect(zTeamInfo.array().safeParse(toWire(selectWorkspace(world).teams)).error).toBeUndefined();
		expect(zWorkItem.array().safeParse(work).error).toBeUndefined();
		expect(zSourceActivity.array().safeParse(activity).error).toBeUndefined();
		expect(zAdmittedWorkDetail.array().safeParse(details).error).toBeUndefined();
		expect(details.length).toBeGreaterThan(5);
	});

	it("counts the same work in the places as in the workspace", () => {
		let inPlaces = 0;
		for (const place of normal.places.filter((entry) => entry.parentId === undefined)) {
			inPlaces += contributions(normal, place.id);
		}
		expect(inPlaces).toBe(contributions(normal));
		expect(selectPlace(normal, "gh:a/tidewater").path.map((step) => step.place.name)).toStrictEqual(
			["tidewater-project", "tidewater"],
		);
	});
});
