import { describe, expect, it } from "vitest";

import { MIN_FOR_MEDIAN } from "@/components/patterns/metrics/age-scale";

import { worldOverview } from "./world-overview";
import { findPlace, reviewResults, waitingForReview } from "./world/world-api";
import { buildWorld, type WorldItem } from "./world/world-model";

// The world on its own fixed clock: the numbers of a test must not move with the day it runs on.
const world = buildWorld();
const itemById = new Map(world.items.map((item) => [item.id, item]));
const readablePlaces = new Set(
	world.places.filter((place) => place.readable).map((place) => place.id),
);
const TOOLS = ["GITHUB", "GITLAB"] as const;

/** The places whose work a scope holds: everything, or the repositories that a team reaches. */
function placesOf(placeId: string | undefined): readonly string[] | undefined {
	return placeId === undefined ? undefined : findPlace(world, placeId).repositoryIds;
}

const isRequest = (item: WorldItem) => item.kind === "scm.pull_request";
const byText = (one: string, other: string) => one.localeCompare(other);
const sum = (numbers: readonly (number | undefined)[]) => {
	let total = 0;
	for (const number of numbers) {
		total += number ?? 0;
	}
	return total;
};

/** Each number of an overview beside the number that it must agree with, counted here from the world. */
function numbersOf(placeId: string | undefined) {
	const overview = worldOverview(world, { placeId });
	const places = placesOf(placeId);
	const items = world.items.filter((item) => places === undefined || places.includes(item.placeId));
	const { from, to } = overview.period.span;
	const openWork = overview.openWork ?? [];
	const flows = overview.flows ?? [];
	const tables = overview.places ?? [];
	const requested = (places ?? [undefined]).flatMap((place) =>
		waitingForReview(world, { placeId: place, personId: world.cast.mondayReader }),
	);
	const ofTool = (tool: string) => {
		const requests = items.filter((item) => item.tool === tool && isRequest(item));
		const open = requests.filter((item) => item.state === "OPEN");
		const lanes = openWork.find((work) => work.provider === tool)?.lanes ?? [];
		const inLanes = lanes.flatMap((lane) => lane.items.map((item) => item.key));
		const review = lanes.find((lane) => lane.key === "review")?.items ?? [];
		// A repository or a project. A team counts the same requests a second time.
		const rows = tables
			.filter((table) => table.provider === tool && table.key.endsWith(":scm.repository"))
			.flatMap((table) => table.rows);
		const flow = flows.find((entry) => entry.provider === tool);
		return {
			lanes: {
				listed: [...inLanes].sort(byText),
				open: open.map((item) => item.id).sort(byText),
			},
			open: {
				inTables: sum(rows.map((row) => row.open)),
				inWorld: open.filter((item) => readablePlaces.has(item.placeId)).length,
			},
			reviewRequested: {
				inTables: sum(rows.map((row) => row.reviewRequested)),
				inLane: review.filter((item) => readablePlaces.has(itemById.get(item.key)?.placeId ?? ""))
					.length,
			},
			attention: {
				count: sum(
					(overview.attention ?? [])
						.filter((entry) => entry.provider === tool && entry.label === "Review requests")
						.map((entry) => entry.count),
				),
				list: requested.filter((request) => itemById.get(String(request.item.id))?.tool === tool)
					.length,
			},
			merged: {
				inFlow: flow?.merged.count ?? 0,
				inWorld: requests.filter(
					(item) =>
						item.state === "MERGED" &&
						item.closedAt !== undefined &&
						item.closedAt >= from &&
						item.closedAt < to,
				).length,
				sinceLastVisit: sum(
					(overview.since?.facts ?? [])
						.filter((fact) => fact.provider === tool && fact.kind === "scm.pull_request")
						.map((fact) => fact.count),
				),
			},
			steps: (flow?.steps ?? []).map((step) => ({
				count: step.count,
				hasTypical: step.typical !== undefined,
				enough: step.count >= MIN_FOR_MEDIAN,
			})),
			reviewing: (overview.reviewing ?? [])
				.filter((entry) => entry.provider === tool)
				.map(({ merged, distribution }) => ({
					merged: merged.count,
					byPeople: merged.byPeople.count,
					reviewers: distribution?.reviewers ?? 0,
					halfBy: distribution?.halfBy ?? 0,
				})),
		};
	};
	const practices = overview.practices?.rows ?? [];
	return {
		tools: TOOLS.map((tool) => ofTool(tool)),
		tables: tables.map((table) => ({ total: table.total, rows: table.rows.length })),
		problems: {
			inBlock: sum(practices.flatMap((row) => [row.elsewhere, ...Object.values(row.open)])),
			// The read of the world: one for the workspace, one for each repository of a team.
			inWorld: sum(
				(places ?? [undefined]).flatMap((place) =>
					reviewResults(world, { placeId: place }).byPractice.map(
						(practice) => practice.openProblems,
					),
				),
			),
		},
	};
}

describe.each([
	["the workspace", undefined],
	["the weekly team", world.picks.weeklyTeam],
])("the overview of %s", (_name, placeId) => {
	const numbers = numbersOf(placeId);

	it("puts each open request of a tool into one lane", () => {
		for (const { lanes } of numbers.tools) {
			expect(lanes.listed).toStrictEqual(lanes.open);
		}
	});

	it("counts in the review results the problems that the world counts", () => {
		expect(numbers.problems.inWorld).toBeGreaterThan(0);
		expect(numbers.problems.inBlock).toBe(numbers.problems.inWorld);
	});

	it("counts in the tables the open requests of the world", () => {
		for (const { open } of numbers.tools) {
			expect(open.inTables).toBe(open.inWorld);
		}
	});

	it("counts in the tables the requests of the lane Review requested", () => {
		for (const { reviewRequested } of numbers.tools) {
			expect(reviewRequested.inTables).toBe(reviewRequested.inLane);
		}
	});

	it("counts for the reader the review requests that the world lists", () => {
		for (const { attention } of numbers.tools) {
			expect(attention.count).toBe(attention.list);
		}
		expect(numbers.tools.some(({ attention }) => attention.count > 0)).toBe(true);
	});

	it("counts the merged requests of the period, and no more since the last visit", () => {
		for (const { merged } of numbers.tools) {
			expect(merged.inFlow).toBe(merged.inWorld);
			expect(merged.sinceLastVisit).toBeLessThanOrEqual(merged.inFlow);
		}
	});

	it("counts for the code reviews of each tool the requests that its flow counts as merged", () => {
		for (const { reviewing, merged } of numbers.tools) {
			expect(reviewing.length).toBeLessThanOrEqual(1);
			expect(sum(reviewing.map((entry) => entry.merged))).toBe(merged.inFlow);
			expect(reviewing.every((entry) => entry.byPeople <= entry.merged)).toBe(true);
			expect(reviewing.every((entry) => entry.halfBy <= entry.reviewers)).toBe(true);
		}
		expect(
			numbers.tools.some(({ reviewing }) => reviewing.some((entry) => entry.byPeople > 0)),
		).toBe(true);
	});

	it("gives a step a typical time from five requests on, and counts no more than merged", () => {
		for (const { steps, merged } of numbers.tools) {
			expect(steps.map((step) => step.hasTypical)).toStrictEqual(steps.map((step) => step.enough));
			expect(steps.every((step) => step.count <= merged.inFlow)).toBe(true);
		}
	});

	it("says for each table how many rows it has", () => {
		expect(numbers.tables.length).toBeGreaterThan(0);
		for (const table of numbers.tables) {
			expect(table.rows).toBe(table.total);
		}
	});
});
