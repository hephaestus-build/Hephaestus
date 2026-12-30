import { describe, expect, it } from "vitest";

import { MIN_FOR_MEDIAN } from "@/components/patterns/metrics/age-scale";

import { worldOverview } from "./world-overview";
import { findPlace } from "./world/world-api";
import { buildWorld, type WorldItem } from "./world/world-model";
import { need } from "./world/world-types";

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
	const { from, to } = need(overview.period.span, "span of the period");
	const openWork = overview.openWork ?? [];
	const flows = overview.flows ?? [];
	const tables = overview.places ?? [];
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
		const counts = (overview.measures ?? []).filter((measure) => measure.provider === tool);
		return {
			hasRequests: requests.length > 0,
			counts: counts.map((measure) => measure.label),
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
			merged: {
				inFlow: flow?.merged.count ?? 0,
				inCounts: counts.find((measure) => measure.label.endsWith(" merged"))?.total ?? 0,
				inWorld: requests.filter(
					(item) =>
						item.state === "MERGED" &&
						item.closedAt !== undefined &&
						item.closedAt >= from &&
						item.closedAt < to,
				).length,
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
	return {
		tools: TOOLS.map((tool) => ofTool(tool)),
		tables: tables.map((table) => ({ total: table.total, rows: table.rows.length })),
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

	it("counts the merged requests of the period", () => {
		for (const { merged } of numbers.tools) {
			expect(merged.inFlow).toBe(merged.inWorld);
			expect(merged.inCounts).toBe(merged.inWorld);
		}
	});

	it("starts the counts of a code tool with its requests that merged, then its reviews", () => {
		const tools = numbers.tools.filter((tool) => tool.hasRequests);
		expect(tools.map(({ counts }) => counts.slice(0, 2))).toStrictEqual(
			[
				["Pull requests merged", "Reviews"],
				["Merge requests merged", "Approvals"],
			].slice(0, tools.length),
		);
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

/** What one person did in GitHub in the period, counted here from the world, beside what the overview says. */
function ownNumbers(personId: number) {
	const own = worldOverview(world, { personId });
	const workspace = new Map(
		worldOverview(world).measures?.map((measure) => [measure.key, measure.total]),
	);
	const { from, to } = need(own.period.span, "span of the period");
	const inPeriod = (at: Date | undefined) => at !== undefined && at >= from && at <= to;
	const counted = (label: string) =>
		own.measures?.find((measure) => measure.provider === "GITHUB" && measure.label === label)
			?.total;
	return {
		blocks: Object.keys(own).sort(byText),
		reviews: {
			inCounts: counted("Reviews"),
			inWorld: world.events.filter(
				(event) =>
					event.actorId === personId &&
					event.kind.startsWith("REVIEW_") &&
					itemById.get(event.itemId)?.tool === "GITHUB" &&
					inPeriod(event.at),
			).length,
		},
		merged: {
			inCounts: counted("Pull requests merged"),
			inWorld: world.items.filter(
				(item) =>
					item.tool === "GITHUB" &&
					isRequest(item) &&
					item.authorId === personId &&
					item.state === "MERGED" &&
					inPeriod(item.closedAt),
			).length,
		},
		moreThanTheWorkspace: (own.measures ?? []).filter(
			(measure) => measure.total > (workspace.get(measure.key) ?? 0),
		),
	};
}

describe("the overview of one person", () => {
	const numbers = ownNumbers(world.viewer.personId);

	it("counts what the person did, and nothing of another person", () => {
		expect(numbers.reviews.inCounts).toBe(numbers.reviews.inWorld);
		expect(numbers.merged.inCounts).toBe(numbers.merged.inWorld);
		expect(numbers.reviews.inWorld + numbers.merged.inWorld).toBeGreaterThan(0);
		expect(numbers.moreThanTheWorkspace).toStrictEqual([]);
	});

	it("has the counts and the calendars, and no block that is not a person's", () => {
		expect(numbers.blocks).toStrictEqual(["measures", "period", "years"]);
	});
});
