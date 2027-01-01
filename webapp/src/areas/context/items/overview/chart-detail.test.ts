import { describe, expect, it } from "vitest";

import { type ChartDetailData, type ChartSeries, chartDetailOf, holds } from "./chart-detail";
import type { OverviewMeasure, OverviewYear, WorkOverviewData } from "./work-overview";

const DAY = 24 * 3_600_000;
const FROM = Date.UTC(2026, 10, 1);

function measure(type: string, provider: string, event: string, days: number): OverviewMeasure {
	const key = `${type}.${event}`;
	return {
		key,
		provider,
		kind: type,
		noun: { one: key, many: key },
		label: key,
		total: days,
		previous: 3,
		bucket: "DAY",
		buckets: Array.from({ length: days }, (_, day) => ({ start: FROM + day * DAY, count: 1 })),
		// The query of a count names its own days. A bar has fewer of them.
		query: `event=${event}&from=2026-11-01&of=activity&to=2026-12-01&type=${type}`,
	};
}

const year = (key: string, provider: string): OverviewYear => ({
	key,
	provider,
	title: key,
	noun: { one: "one", many: "many" },
	span: { from: new Date(FROM), to: new Date(FROM + 7 * DAY) },
	days: [],
	weeks: [1],
});

function overview(days: number, more: Partial<WorkOverviewData> = {}): WorkOverviewData {
	return {
		period: {
			label: `Last ${days} days`,
			previous: `Previous ${days} days`,
			span: { from: new Date(FROM), to: new Date(FROM + days * DAY) },
		},
		measures: [
			measure("github.issue", "GITHUB", "closed", days),
			measure("github.issue", "GITHUB", "opened", days),
			measure("slack.thread", "SLACK", "message", days),
		],
		...more,
	};
}

function barsOf(detail: ChartDetailData | undefined): readonly ChartSeries[] {
	return detail?.chart?.form === "bars" ? detail.chart.series : [];
}

describe("chartDetailOf", () => {
	it("gives the card every type with the step that narrows to it", () => {
		const detail = chartDetailOf(overview(30), { chart: "measures", query: {} });
		expect(detail?.chart?.form).toBe("bars");
		const series = barsOf(detail);
		expect(series.map(({ patch }) => patch)).toStrictEqual([
			{ type: ["github.issue"], rest: "event=closed&of=activity" },
			{ type: ["github.issue"], rest: "event=opened&of=activity" },
			{ type: ["slack.thread"], rest: "event=message&of=activity" },
		]);
		expect(series[0]?.buckets).toHaveLength(30);
		expect(series[0]?.buckets[0]?.patch).toStrictEqual({ from: "2026-11-01", to: "2026-11-02" });
	});

	it("gives one mark the same data narrowed to it, with no further step", () => {
		const detail = chartDetailOf(overview(30), {
			chart: "measures",
			query: { type: ["slack.thread"] },
		});
		const series = barsOf(detail);
		expect(series.map(({ key, patch }) => [key, patch])).toStrictEqual([
			["slack.thread.message", undefined],
		]);
		expect(detail?.sources).toStrictEqual([{ provider: "SLACK" }]);
	});

	it("narrows to one of two counts of the same type", () => {
		const detail = chartDetailOf(overview(30), {
			chart: "measures",
			query: { type: ["github.issue"], rest: "event=opened&of=activity" },
		});
		expect(barsOf(detail).map(({ key }) => key)).toStrictEqual(["github.issue.opened"]);
	});

	it("keeps the weeks of the server, each with its days inside the period", () => {
		// The period starts on a Sunday, so its first week starts six days before it.
		const monday = FROM - 6 * DAY;
		const weeks = {
			...measure("slack.thread", "SLACK", "message", 1),
			bucket: "WEEK" as const,
			buckets: [0, 1, 2].map((week) => ({ start: monday + week * 7 * DAY, count: 4 - week })),
		};
		const detail = chartDetailOf(overview(10, { measures: [weeks] }), {
			chart: "measures",
			query: {},
		});
		expect(barsOf(detail)[0]?.buckets).toStrictEqual([
			{ start: monday, count: 4, patch: { from: "2026-11-01", to: "2026-11-02" } },
			{ start: monday + 7 * DAY, count: 3, patch: { from: "2026-11-02", to: "2026-11-09" } },
			{ start: monday + 14 * DAY, count: 2, patch: { from: "2026-11-09", to: "2026-11-11" } },
		]);
	});

	it("names each tool of the chart once", () => {
		const detail = chartDetailOf(overview(30), { chart: "measures", query: {} });
		expect(detail?.sources).toStrictEqual([{ provider: "GITHUB" }, { provider: "SLACK" }]);
	});

	it("gives the card of one tool only the part of that tool", () => {
		const detail = chartDetailOf(overview(30), { chart: "measures", query: {}, provider: "SLACK" });
		expect(barsOf(detail).map(({ key }) => key)).toStrictEqual(["slack.thread.message"]);
		expect(detail?.sources?.map(({ provider }) => provider)).toStrictEqual(["SLACK"]);
	});

	it("narrows the calendars to the type of the week that opened them", () => {
		const issues = year("github.issue", "GITHUB");
		const threads = year("slack.thread", "SLACK");
		const years = [issues, threads];
		const calendarsOf = (query: { type?: string[]; from?: string; to?: string }) =>
			chartDetailOf(overview(30, { years }), { chart: "years", query })?.chart;

		expect(calendarsOf({})).toStrictEqual({ form: "calendar", years });
		expect(
			calendarsOf({ type: ["slack.thread"], from: "2026-11-02", to: "2026-11-09" }),
		).toStrictEqual({ form: "calendar", years: [threads] });
	});

	it("has no detail where the chart has no data", () => {
		const empty = overview(30, { measures: undefined });
		for (const chart of ["measures", "openRequests", "flows", "reviewing", "years"] as const) {
			expect(chartDetailOf(empty, { chart, query: {} })).toBeUndefined();
		}
		expect(
			chartDetailOf(overview(30), { chart: "measures", query: { type: ["outline.document"] } }),
		).toBeUndefined();
	});
});

describe("holds", () => {
	it("is true only where the query already has the filters of the mark", () => {
		expect(holds({ type: ["a"], status: ["open"] }, { type: ["a"] })).toBe(true);
		expect(holds({ type: ["a", "b"] }, { type: ["a"] })).toBe(false);
		expect(holds({}, { type: ["a"] })).toBe(false);
	});
});
