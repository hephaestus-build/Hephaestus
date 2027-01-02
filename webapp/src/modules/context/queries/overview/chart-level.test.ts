import { expect, it } from "vitest";

import { chartDays, chartLevelId, chartLevelOf } from "./chart-level";

it("reads the chart, its tool and its period before the query, and writes the same text back", () => {
	const id = "chart=measures&provider=SLACK&period=month&type=slack.message&from=2026-03-02";
	const level = chartLevelOf(id);
	expect(level).toStrictEqual({
		chart: "measures",
		provider: "SLACK",
		period: "month",
		query: { type: ["slack.message"], from: "2026-03-02" },
	});
	expect(chartLevelId(level)).toBe(id);
	expect(chartLevelId({ chart: "years", query: {} })).toBe("chart=years");
});

it("lists work only where the id names no chart of the overview", () => {
	expect(chartLevelOf("type=github.pull_request")).toStrictEqual({
		query: { type: ["github.pull_request"] },
	});
	expect(chartLevelOf("chart=scores&period=week&status=open")).toStrictEqual({
		query: { status: ["open"] },
	});
	expect(chartLevelOf("chart=years&period=decade").period).toBeUndefined();
});

it("counts the days of a mark, else the period of the switch, which starts as the page's", () => {
	const today = new Date(2026, 2, 20);
	const page = { kind: "preset", preset: "30d" } as const;
	expect(chartDays({ query: {} }, page, today)).toStrictEqual({
		named: "month",
		period: page,
	});
	expect(chartDays({ period: "week", query: {} }, page, today)).toStrictEqual({
		named: "week",
		period: { kind: "custom", from: new Date(2026, 2, 14), to: today },
	});
	// `to` of a mark is the first day after it.
	expect(
		chartDays({ period: "year", query: { from: "2026-03-02", to: "2026-03-09" } }, page, today),
	).toStrictEqual({
		period: { kind: "custom", from: new Date(2026, 2, 2), to: new Date(2026, 2, 8) },
	});
	const ownDays = { kind: "custom", from: new Date(2026, 2, 2), to: new Date(2026, 2, 8) } as const;
	expect(chartDays({ query: {} }, ownDays, today).named).toBe("quarter");
	// The calendar counts a year, whatever the page or an old link says.
	expect(chartDays({ chart: "years", period: "month", query: {} }, page, today)).toStrictEqual({
		period: { kind: "preset", preset: "1y" },
	});
});
