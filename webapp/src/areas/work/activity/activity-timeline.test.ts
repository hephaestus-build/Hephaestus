import { describe, expect, it } from "vitest";
import { itemOfLevel } from "@/integrations/levels/level-kinds";
import { isVisibleReference } from "@/lib/item-reference";
import { GITLAB_WORK_LOG, WORK_LOG } from "@/stories/activity-story-data";
import { notes, board } from "@/stories/integrations/examples";
import {
	byLatestPlace,
	cellEvents,
	timelineAxis,
	memberActivity,
	timelineItems,
} from "./activity-timeline";

function required<T>(entry: T | undefined) {
	if (entry === undefined) {
		throw new Error("Missing test fixture");
	}
	return entry;
}
function hiddenPlace() {
	const item = required(WORK_LOG[0]);
	const { work } = item;
	if (!work || !isVisibleReference(work.reference)) {
		throw new Error("Missing work");
	}
	return {
		...item,
		work: { ...work, reference: { ...work.reference, place: { availability: "UNAVAILABLE" } } },
	};
}

describe("byLatestPlace", () => {
	it("orders places and their work by the latest activity across pages", () => {
		const old = required(WORK_LOG[3]);
		const newest = required(WORK_LOG[0]);
		const middle = required(GITLAB_WORK_LOG[1]);
		const places = byLatestPlace([old, middle, newest]);
		expect(places.map(({ items }) => items)).toStrictEqual([[newest, old], [middle]]);
	});
	it("never recovers an unavailable place from repository metadata", () => {
		expect(byLatestPlace([hiddenPlace()])[0]?.place).toBeUndefined();
	});
});

const day = (date: number, hour = 0) => new Date(2026, 2, date, hour);

it("names the work that the rows open, in the order of the rows", () => {
	const old = { ...required(WORK_LOG[3]), itemId: "old" };
	const newest = { ...required(WORK_LOG[0]), itemId: "newest" };
	const middle = { ...required(GITLAB_WORK_LOG[1]), itemId: "middle" };
	const linked = { ...required(WORK_LOG[1]), itemId: "linked", hasLinkedWork: true };
	const unread = { ...required(WORK_LOG[2]), itemId: undefined };
	const rows = timelineItems(
		[old, linked, middle, unread, newest],
		{ kind: "preset", preset: "all" },
		day(10),
	);
	expect(rows.map(({ id }) => itemOfLevel(id).id)).toStrictEqual(["newest", "old", "middle"]);
	expect(rows.map(({ id }) => itemOfLevel(id).type)).toStrictEqual([
		"github.pull_request",
		"github.pull_request",
		"gitlab.merge_request",
	]);
});

describe("timelineAxis", () => {
	it("uses local days including both selected dates across clock changes", () => {
		const dates = timelineAxis({ kind: "custom", from: day(28), to: day(30) }, day(31), []);
		expect(dates.map((column) => column.first)).toStrictEqual([day(28), day(29), day(30)]);
		expect(dates.at(-1)?.after).toStrictEqual(day(31));
	});
	it("clips the first and last weeks and keeps calendar months distinct across years", () => {
		const weeks = timelineAxis({ kind: "preset", preset: "90d" }, day(31), []);
		expect(weeks[0]?.first).toStrictEqual(new Date(2025, 11, 31));
		expect(weeks[1]?.first.getDay()).toBe(1);
		expect(weeks.at(-1)?.after).toStrictEqual(day(32));
		const months = timelineAxis({ kind: "preset", preset: "1y" }, day(31), []);
		expect(months[0]?.bottom).toBe("2025");
		expect(months.at(-1)?.bottom).toBe("2026");
	});
	it("includes all loaded history without drawing a column for each month", () => {
		const first = new Date(2000, 0, 1);
		const history = timelineAxis({ kind: "preset", preset: "all" }, day(31), [day(1), first]);
		expect(history.length).toBeLessThanOrEqual(14);
		expect(history[0]?.first).toStrictEqual(first);
		expect(history.at(-1)?.after).toStrictEqual(day(32));
	});
});

it("shows the latest decision in a crowded cell and keeps every event in that interval", () => {
	const [column] = timelineAxis({ kind: "custom", from: day(1), to: day(2) }, day(31), []);
	const comment = { at: day(1, 17), decisive: false };
	const approval = { at: day(1, 16), decisive: true };
	const changesRequested = { at: day(1), decisive: true };
	const tomorrow = { at: day(2), decisive: true };
	const today = [comment, approval, changesRequested];
	expect(cellEvents([tomorrow, ...today], required(column))).toStrictEqual({
		primary: approval,
		inside: today,
	});
});

it("orders other tools by the reader’s own review only within the selected period", () => {
	const period = { kind: "custom", from: day(1), to: day(7) } as const;
	const draft = {
		reference: notes,
		itemId: "draft",
		hasLinkedWork: false,
		lastOccurredAt: day(2),
		occurrences: [{ kind: "PUBLISHED", occurredAt: day(2) }],
		actions: [{ kind: "PUBLISHED", count: 1 }],
		omitted: 0,
	};
	const submission = {
		...draft,
		reference: board,
		itemId: "submission",
		lastOccurredAt: day(3),
		occurrences: [{ kind: "SUBMITTED", occurredAt: day(3) }],
		actions: [{ kind: "SUBMITTED", count: 1 }],
	};
	const history = (recordedAt: Date) =>
		memberActivity([], period, day(10), [
			submission,
			{
				...draft,
				outcome: {
					reviewId: "review",
					aboutYou: [],
					resultIds: ["result"],
					counts: { MET: 1 },
					recordedAt,
				},
			},
		]).places.flatMap((group) => group.items);
	expect(history(day(6))[0]).toMatchObject({ itemId: "draft" });
	expect(history(day(8))[0]).toBe(submission);
	expect(history(day(8))[1]?.outcome).toBeUndefined();
});
