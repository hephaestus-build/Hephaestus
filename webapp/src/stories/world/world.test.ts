import { describe, expect, it } from "vitest";

import { zAdmittedWorkDetail, zPublicActivity, zSourceActivity, zWorkItem } from "@/api/zod.gen";
import { toWire } from "@/test/to-wire";

import {
	activityPeople,
	selectItem,
	selectPerson,
	selectPlace,
	selectPublicPage,
	selectWorkspace,
	sourceActivity,
	workDetail,
	workItem,
} from "./world-api";
import { buildWorld, WORLD_NOW, type World, type WorldItem } from "./world-model";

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
			Object.values({ ...world.picks }).map((id) => selectItem(world, id)),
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
		const details = Object.values({ ...world.picks })
			.map((id) => selectItem(world, id).item)
			.filter((item) => item.readable)
			.map((item) => toWire(workDetail(world, item)));
		expect(zWorkItem.array().safeParse(work).error).toBeUndefined();
		expect(zSourceActivity.array().safeParse(activity).error).toBeUndefined();
		expect(zAdmittedWorkDetail.array().safeParse(details).error).toBeUndefined();
		expect(
			zPublicActivity.safeParse(toWire(selectPublicPage(world).activity)).error,
		).toBeUndefined();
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
