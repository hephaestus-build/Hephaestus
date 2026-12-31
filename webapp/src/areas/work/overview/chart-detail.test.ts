import { describe, expect, it } from "vitest";

import { type ChartDetailData, type ChartSeries, chartDetailOf, holds } from "./chart-detail";
import type { OverviewMeasure, OverviewYear, WorkOverviewData } from "./work-overview";

const DAY = 24 * 3_600_000;
const FROM = Date.UTC(2026, 10, 1);

function measure(key: string, provider: string, kind: string, days: number): OverviewMeasure {
	return {
		key,
		provider,
		kind,
		label: key,
		total: days,
		previous: 3,
		bucket: "DAY",
		buckets: Array.from({ length: days }, (_, day) => ({ start: FROM + day * DAY, count: 1 })),
		query: "",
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
			measure("issues", "GITHUB", "scm.issue", days),
			measure("threads", "SLACK", "chat.thread", days),
		],
		places: [
			{
				key: "channels",
				title: "Channels",
				noun: { one: "channel", many: "channels" },
				provider: "SLACK",
				rows: [],
				total: 4,
				query: "",
			},
		],
		...more,
	};
}

const typeKey = (provider: string, kind: string) => `${provider.toLowerCase()}:${kind}`;
function barsOf(detail: ChartDetailData | undefined): readonly ChartSeries[] {
	return detail?.chart?.form === "bars" ? detail.chart.series : [];
}

describe("chartDetailOf", () => {
	it("gives the card every type with the step that narrows to it", () => {
		const detail = chartDetailOf(overview(30), { chart: "measures", query: {} }, typeKey);
		expect(detail?.chart?.form).toBe("bars");
		const series = barsOf(detail);
		expect(series.map(({ patch }) => patch)).toStrictEqual([
			{ type: ["github:scm.issue"] },
			{ type: ["slack:chat.thread"] },
		]);
		expect(series[0]?.buckets).toHaveLength(30);
		expect(series[0]?.buckets[0]?.patch).toStrictEqual({ from: "2026-11-01", to: "2026-11-02" });
	});

	it("gives one mark the same data narrowed to it, with no further step", () => {
		const detail = chartDetailOf(
			overview(30),
			{ chart: "measures", query: { type: ["slack:chat.thread"] } },
			typeKey,
		);
		const series = barsOf(detail);
		expect(series.map(({ key, patch }) => [key, patch])).toStrictEqual([["threads", undefined]]);
		expect(detail?.sources).toStrictEqual([
			{ provider: "SLACK", places: [{ count: 4, noun: { one: "channel", many: "channels" } }] },
		]);
	});

	it("counts a longer period in runs of seven days, the last one to the end of the period", () => {
		const detail = chartDetailOf(overview(90), { chart: "measures", query: {} }, typeKey);
		const series = barsOf(detail);
		expect(series[0]?.bucket).toBe("WEEK");
		expect(series[0]?.buckets.map(({ count }) => count)).toStrictEqual([
			...Array.from({ length: 12 }, () => 7),
			6,
		]);
		expect(series[0]?.buckets.at(-1)?.patch).toStrictEqual({
			from: "2027-01-24",
			to: "2027-01-30",
		});
	});

	it("names each tool of the chart once, and no places where the tool has none", () => {
		const detail = chartDetailOf(overview(30), { chart: "measures", query: {} }, typeKey);
		expect(
			detail?.sources?.map(({ provider, places }) => [provider, places?.length]),
		).toStrictEqual([
			["GITHUB", undefined],
			["SLACK", 1],
		]);
	});

	it("gives the card of one tool only the part of that tool", () => {
		const detail = chartDetailOf(
			overview(30),
			{ chart: "measures", query: {}, provider: "SLACK" },
			typeKey,
		);
		expect(barsOf(detail).map(({ key }) => key)).toStrictEqual(["threads"]);
		expect(detail?.sources?.map(({ provider }) => provider)).toStrictEqual(["SLACK"]);
	});

	it("narrows the calendars to the type of the week that opened them", () => {
		const issues = year("github.issue", "GITHUB");
		const threads = year("slack.thread", "SLACK");
		const years = [issues, threads];
		const calendarsOf = (query: { type?: string[]; from?: string; to?: string }) =>
			chartDetailOf(overview(30, { years }), { chart: "years", query }, typeKey)?.chart;

		expect(calendarsOf({})).toStrictEqual({ form: "calendar", years });
		expect(
			calendarsOf({ type: ["slack.thread"], from: "2026-11-02", to: "2026-11-09" }),
		).toStrictEqual({ form: "calendar", years: [threads] });
	});

	it("has no detail where the chart has no data", () => {
		const empty = overview(30, { measures: undefined });
		for (const chart of [
			"measures",
			"openRequests",
			"flows",
			"reviewing",
			"years",
			"places",
			"newcomers",
		] as const) {
			expect(chartDetailOf(empty, { chart, query: {} }, typeKey)).toBeUndefined();
		}
		expect(
			chartDetailOf(
				overview(30),
				{ chart: "measures", query: { type: ["outline:docs.document"] } },
				typeKey,
			),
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
