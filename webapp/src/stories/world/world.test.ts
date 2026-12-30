import { describe, expect, it } from "vitest";

import type { WorkFile } from "@/api/types.gen";
import {
	zAdmittedWorkDetail,
	zOutlineDocumentPage,
	zPerson,
	zTool,
	zWorkPlace,
	zSourceActivity,
	zTeamInfo,
	zWorkItem,
} from "@/api/zod.gen";
import { toWire } from "@/test/to-wire";

import {
	activityPeople,
	releasesIn,
	personReference,
	waitingForReview,
	selectItem,
	selectPerson,
	selectPlace,
	selectWorkspace,
	documentPage,
	workDetail,
	workItem,
} from "./world-api";
import { buildWorld, WORLD_NOW, type World, type WorldItem } from "./world-model";
import { selectPeople } from "./world-people-api";
import { practiceReview } from "./world-practice";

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
/** The place keys of accounts that name no place of the same answer. */
const unknownPlaceKeys = (world: World) => {
	const { places, people } = selectPeople(world);
	const keys = new Set(places.map((place) => place.key));
	return people
		.flatMap((person) => person.accounts)
		.flatMap((account) => account.places)
		.filter((place) => !keys.has(place.placeKey)).length;
};
/** The request to the reader, its issue and the thread behind it: each mention lands on a part of the detail. */
const mondayChain = (world: World) => {
	const { picks } = world;
	const { detail, links } = selectItem(world, picks.mondayPullRequest);
	const closes = links.find((link) => link.item.id === picks.mondayIssue);
	const issue = selectItem(world, picks.mondayIssue);
	const discussed = issue.links.find((link) => link.kind === "DISCUSSED_IN");
	const thread = workDetail(world, discussed?.item ?? issue.item).discussion;
	const named = thread?.messages.find((message) => message.ts === discussed?.there?.id);
	return {
		kinds: [closes?.kind, discussed?.kind],
		description: detail?.github?.body?.startsWith(closes?.here?.text ?? "none"),
		issueComment: issue.detail?.github?.discussions.threads.some(
			(entry) => entry.id === closes?.there?.id,
		),
		named: named?.text === discussed?.there?.text,
		decided: thread?.messages.some((message) => message.text.startsWith("Decision then:")),
	};
};
/** The open point of that request: its commits, the code on its line, and the thread of the tool there. */
const mondayPoint = (world: World) => {
	const { practice, detail } = selectItem(world, world.picks.mondayPullRequest);
	const change = detail?.github;
	const point = practice?.points[0];
	const onLine = change?.discussions.threads.find((entry) => entry.id === point?.threadId);
	const commits = practice?.commits ?? [];
	const file = change?.changes?.files.find((entry) => entry.path === point?.path);
	return {
		commits: commits.length,
		firstSeen: point?.firstSeenSha === commits[1]?.sha,
		stillIn: point?.stillInSha === commits[2]?.sha && change?.headSha === commits[2]?.sha,
		code: file?.lines.find((entry) => entry.newLine === point?.line)?.text.trim(),
		anchor: [
			onLine?.anchor?.original,
			onLine?.anchor?.line,
			onLine?.anchor?.sha === commits[1]?.sha,
		],
		asked: onLine?.comments[0]?.body.includes("twice in one batch"),
		sums: change?.additions === sumOf(change?.changes?.files),
		side: [change?.labels.length, change?.checkRuns?.runs.length],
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
		.map((item) => ({
			...workDetail(world, item),
			document: item.kind === "docs.document" ? documentPage(world, item).document : undefined,
		}))
		.filter(
			(detail) =>
				repeats(detail.discussion?.messages.map((message) => message.text) ?? []) ||
				repeats(detail.document?.comments.map((comment) => comment.body) ?? []) ||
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
const undeclaredKinds = (world: World) => {
	const { places, tools } = selectPeople(world);
	const declared = new Set(
		tools.flatMap((tool) => tool.placeKinds.map((kind) => `${tool.key}:${kind.code}`)),
	);
	return places.filter(
		(place) => place.tool !== "FIGMA" && !declared.has(`${place.tool}:${place.kind ?? ""}`),
	).length;
};
const waitingHours = (world: World) =>
	waitingForReview(world, { personId: world.cast.mondayReader }).map((request) =>
		Math.round((WORLD_NOW.getTime() - request.requestedAt.getTime()) / 3_600_000),
	);
const resultSums = (world: World) => {
	const results = selectWorkspace(world).reviewResults;
	let open = 0;
	let inPlaces = 0;
	for (const practice of results.byPractice) {
		open += practice.openProblems;
	}
	for (const place of results.byPlace) {
		inPlaces += place.openProblems;
	}
	return { open, inPlaces, reviewed: results.reviewed, text: JSON.stringify(results) };
};
const reviewed = (world: World) =>
	count(world.items, (item) => practiceReview(world, item) !== undefined);
/** A piece of work that the reader may not open. */
const closedWork = (world: World) =>
	selectItem(world, world.items.find((item) => !item.readable)?.id ?? "");
const inOneToolOnly = (world: World) =>
	count(
		world.people,
		(person) => person.kind === "PERSON" && Object.keys(person.handles).length === 1,
	);
const crossesTools = (world: World) => {
	const toolOf = new Map(world.items.map((item) => [item.id, item.tool]));
	return count(world.items, (item) =>
		item.links.some((link) => {
			const tool = toolOf.get(link.itemId);
			return tool !== undefined && tool !== item.tool;
		}),
	);
};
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
		const { items, people, picks } = normal;
		expect(count(items, (item) => item.authorId === undefined)).toBeGreaterThan(0);
		expect(count(items, (item) => item.title.length > 250)).toBeGreaterThan(0);
		expect(count(items, (item) => item.title.length < 4)).toBeGreaterThan(0);
		expect(crossesTools(normal)).toBeGreaterThan(5);
		expect(count(people, (person) => person.name === undefined)).toBeGreaterThan(0);
		expect(count(people, (person) => !person.hasAvatar)).toBeGreaterThan(0);
		expect(inOneToolOnly(normal)).toBeGreaterThan(0);
		expect(closedWork(normal)).toMatchObject({
			detail: undefined,
			reference: { availability: "UNAVAILABLE" },
		});
		expect(selectItem(normal, picks.hugePullRequest).item.reviewCount).toBeGreaterThan(20);
	});

	it("has the work and the places that stories open by name", () => {
		const { picks } = normal;
		expect(pickedItems(normal)).toHaveLength(7);
		expect(waitingHours(normal)).toStrictEqual([64, 10]);
		expect(waitingForReview(normal, { placeId: picks.weeklyTeam }).length).toBeGreaterThan(0);
		expect(selectPlace(normal, picks.weeklyTeam).repositories.length).toBeGreaterThan(0);
		expect(mergedLately(normal, picks.quietTeam)).toBe(0);
		expect(waitingForReview(normal, { placeId: picks.quietTeam }).length).toBeGreaterThan(0);
		expect(releasesIn(normal).map((release) => release.tag)).toContain("v3.0.0");
		expect(reviewed(normal)).toBeGreaterThan(50);
		expect(mondayChain(normal)).toStrictEqual({
			kinds: ["CLOSES", "DISCUSSED_IN"],
			description: true,
			issueComment: true,
			named: true,
			decided: true,
		});
		expect(mondayPoint(normal)).toStrictEqual({
			commits: 3,
			firstSeen: true,
			stillIn: true,
			code: "if key in seen:",
			anchor: [true, 44, true],
			asked: true,
			sums: true,
			side: [2, 6],
		});
		expect(mondayChain(small).kinds).toStrictEqual(["CLOSES", "DISCUSSED_IN"]);
		expect(
			selectPerson(normal, normal.cast.mondayReader).openWork.reviewRequests.content,
		).toHaveLength(2);
	});

	it("reads like real work: code, talk and faces", () => {
		expect(repeatingThreads(normal)).toBe(0);
		expect(withFiles(normal)).toBeGreaterThan(400);
		const seen = faces(normal);
		expect(seen.without).toBe(30);
		expect(seen.drawn).toBe(normal.people.length - 30);
		expect(seen.different).toBeGreaterThan(40);
	});

	it("sums the review results by practice and by place, without a person", () => {
		const sums = resultSums(normal);
		expect(sums.open).toBeGreaterThan(5);
		expect(sums.inPlaces).toBe(sums.open);
		expect(sums.reviewed).toBe(reviewed(normal));
		expect(sums.text).not.toMatch(/login|displayName|authorId|personId/u);
		expect(selectPlace(normal, "gh:a/tidewater").reviewResults.reviewed).toBeLessThan(
			sums.reviewed,
		);
	});

	it("gives places and people with the same keys", () => {
		expect(undeclaredKinds(normal)).toBe(0);
		expect(unknownPlaceKeys(normal)).toBe(0);
		expect(unknownPlaceKeys(small)).toBe(0);
		const { places, people } = selectPeople(normal);
		expect(places.length).toBeGreaterThan(50);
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
		const activity = selectWorkspace(world).activity.map((entry) => toWire(entry));
		const details = pickedItems(world)
			.filter((item) => item.readable)
			.map((item) => toWire(workDetail(world, item)));
		const { places, tools, people } = selectPeople(world);
		expect(zTool.array().safeParse(toWire(tools)).error).toBeUndefined();
		expect(zWorkPlace.array().safeParse(toWire(places)).error).toBeUndefined();
		expect(zPerson.array().safeParse(toWire(people)).error).toBeUndefined();
		expect(zTeamInfo.array().safeParse(toWire(selectWorkspace(world).teams)).error).toBeUndefined();
		expect(zWorkItem.array().safeParse(work).error).toBeUndefined();
		expect(zSourceActivity.array().safeParse(activity).error).toBeUndefined();
		const documents = pickedItems(world)
			.filter((item) => item.kind === "docs.document")
			.filter((item) => item.readable)
			.map((item) => toWire(documentPage(world, item)));
		expect(zOutlineDocumentPage.array().safeParse(documents).error).toBeUndefined();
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
