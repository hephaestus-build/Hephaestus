import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import { withStandardPage } from "@/stories/decorators";
import { STORY_NOW } from "@/stories/story-clock";

import {
	dayOfMonth,
	eurRate,
	STORY_MONTH,
	usageReport,
	withMonthTotals,
	withOwnProvider,
} from "./fixtures";
import { addMonths, formatDayLabel, formatMonthLabel } from "./usage-utils";
import { WorkspaceUsageReport } from "./WorkspaceUsageReport";

const FX_DISCLOSURE = /reference rate published on/u;
const ESTIMATE_LABEL = /^about /u;

const LAST_MONTH = addMonths(STORY_MONTH, -1);

const baseReport = usageReport();
const capped = withOwnProvider(baseReport);

const meta = preview.meta({
	component: WorkspaceUsageReport,
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<PageLayout>
				<Story />
			</PageLayout>
		),
		withStandardPage,
	],
	args: {
		report: capped,
		month: STORY_MONTH,
		isCurrentMonth: true,
		workspaceSlug: "acme",
		now: new Date(STORY_NOW),
		onEditOwnProviderCap: fn(),
	},
});

async function tileOf(
	canvas: StoryContext["canvas"],
	purse: "Shared models" | "Own provider",
): Promise<HTMLElement> {
	const spend = await canvas.findByRole("region", { name: /^Spend /u });
	const title = within(spend).getByText(purse);
	const tile = title.closest("[data-slot='card']");
	if (!(tile instanceof HTMLElement)) {
		throw new Error(`No tile is titled ${purse}.`);
	}
	return tile;
}

export const AfterRetention = meta.story({
	args: { report: { ...capped, instanceTotalCostUsd: capped.instanceTotalCostUsd + 1 } },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByText(/tables include only calls with saved details/u),
		).toBeVisible();
	},
});

export const NoCallDetailsLeft = meta.story({
	args: { report: { ...capped, byJobType: [], byDay: [] } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/details expire/u)).toBeVisible();
		await expect(canvas.queryByRole("table")).toBeNull();
		await expect(canvas.queryByText(/No AI usage/u)).toBeNull();
	},
});

export const BothCapsHealthy = meta.story({
	play: async ({ canvas }) => {
		await canvas.findByRole("region", { name: "Spend this month" });
		await expect(canvas.queryByRole("status")).toBeNull();
		await expect(canvas.queryByText(FX_DISCLOSURE)).toBeNull();
		await expect(canvas.queryAllByLabelText(ESTIMATE_LABEL)).toHaveLength(0);
		const spend = within(canvas.getByRole("region", { name: "Spend this month" }));
		spend.getByRole("button", { name: "Change provider cap" });

		const shared = within(await tileOf(canvas, "Shared models"));
		await expect(shared.getByText("$13.48")).toBeVisible();
		await expect(shared.getByText("of $25")).toBeVisible();
		await expect(shared.getByText("Set by an instance admin")).toBeVisible();
		await expect(shared.getByText("54% used")).toBeVisible();
		const own = within(await tileOf(canvas, "Own provider"));
		await expect(own.getByText("of $10")).toBeVisible();
		await expect(own.getByText("Billed to you by your provider")).toBeVisible();
		await expect(canvas.queryByText(/^Near the /u)).toBeNull();
		await expect(canvas.queryByText(/whose usage wasn’t measured$/u)).toBeNull();
		const sharedTile = await tileOf(canvas, "Shared models");
		const ownTile = await tileOf(canvas, "Own provider");
		await expect(sharedTile.getBoundingClientRect().height).toBe(
			ownTile.getBoundingClientRect().height,
		);
	},
});

/** A cap counts each unmeasured call at its upper bound; the tile shows that bound apart, never as spend. */
export const UnmeasuredCalls = meta.story({
	args: {
		report: {
			...capped,
			instanceUnmeasured: { calls: 3, upperBoundUsd: 0.42 },
			ownProviderUnmeasured: { calls: 1, upperBoundUsd: 0.05 },
		},
	},
	play: async ({ canvas }) => {
		const shared = within(await tileOf(canvas, "Shared models"));
		await expect(shared.getByText("$13.48")).toBeVisible();
		await expect(
			shared.getByText("Up to $0.42 more from 3 calls whose usage wasn’t measured"),
		).toBeVisible();
		const own = within(await tileOf(canvas, "Own provider"));
		await expect(
			own.getByText("Up to $0.05 more from 1 call whose usage wasn’t measured"),
		).toBeVisible();
	},
});

export const NoProviderConnected = meta.story({
	args: { report: baseReport },
	play: async ({ canvas, userEvent }) => {
		const own = within(await tileOf(canvas, "Own provider"));
		own.getByText(/^Work on a provider you connect in/u);
		await expect(canvas.queryByRole("button", { name: /cap/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "All numbers" }));
		const runTypes = within(canvas.getByRole("table", { name: "AI spend by run type" }));
		await expect(runTypes.queryByRole("columnheader", { name: "Own provider" })).toBeNull();
	},
});

/** A workspace admin chose No limit: nothing asks for a choice again. */
export const ProviderNoLimit = meta.story({
	args: {
		report: {
			...capped,
			ownProviderMonthlyBudgetUsd: undefined,
			ownProviderBudgetChoice: "NO_LIMIT",
		},
	},
	play: async ({ canvas }) => {
		const own = within(await tileOf(canvas, "Own provider"));
		own.getByText("No limit");
		own.getByText("Billed to you by your provider");
		await expect(canvas.queryByRole("progressbar", { name: "Your provider cap used" })).toBeNull();
		await expect(canvas.queryByRole("status")).toBeNull();
		canvas.getByRole("button", { name: "Change provider cap" });
	},
});

/** A provider connected after the upgrade has a cap that nobody chose yet, so the page asks its admin. */
export const ConnectedBeforeFirstSpend = meta.story({
	args: {
		report: { ...baseReport, ownProviderInUse: true, ownProviderBudgetChoice: "NOT_CHOSEN" },
	},
	play: async ({ canvas, userEvent }) => {
		const own = within(await tileOf(canvas, "Own provider"));
		await expect(own.getByText("$0.00")).toBeVisible();
		await expect(own.getByText("Not chosen")).toBeVisible();
		own.getByText(
			"No cap is set. Paid models are paused until a workspace admin selects an amount or No limit.",
		);
		const alert = within(canvas.getByRole("status"));
		alert.getByText("Choose a cap for your own provider");
		alert.getByText("Paid models on your provider are paused. Choose a monthly cap or No limit.");
		await expect(canvas.getByRole("button", { name: "Choose provider cap" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "All numbers" }));
		const runTypes = within(canvas.getByRole("table", { name: "AI spend by run type" }));
		await expect(runTypes.getByRole("columnheader", { name: "Own provider" })).toBeVisible();
	},
});

/** An upgrade kept the cap without a limit. It works as before, so a badge names it and nothing alerts. */
export const ProviderNoLimitNotChosenByPerson = meta.story({
	args: {
		report: {
			...capped,
			ownProviderMonthlyBudgetUsd: undefined,
			ownProviderBudgetChoice: "NO_LIMIT_NOT_CHOSEN_BY_PERSON",
		},
	},
	play: async ({ canvas }) => {
		const own = within(await tileOf(canvas, "Own provider"));
		await expect(own.getByText("No limit (inherited on upgrade)")).toBeVisible();
		own.getByText(
			"An upgrade left this cap uncapped. A workspace admin must confirm No limit or set an amount.",
		);
		await expect(canvas.queryByRole("status")).toBeNull();
		canvas.getByRole("button", { name: "Choose provider cap" });
	},
});

export const SharedNoLimit = meta.story({
	args: {
		report: { ...capped, instanceMonthlyBudgetUsd: undefined, instanceBudgetChoice: "NO_LIMIT" },
	},
	play: async ({ canvas }) => {
		const shared = within(await tileOf(canvas, "Shared models"));
		shared.getByText("No limit");
		shared.getByText("Set by an instance admin");
		await expect(
			canvas.queryByRole("progressbar", { name: "Shared-model budget used" }),
		).toBeNull();
	},
});

/** Only an instance admin chooses this budget, so the page says who, and offers no control for it. */
export const SharedBudgetNotChosen = meta.story({
	args: {
		report: { ...capped, instanceMonthlyBudgetUsd: undefined, instanceBudgetChoice: "NOT_CHOSEN" },
	},
	play: async ({ canvas }) => {
		const shared = within(await tileOf(canvas, "Shared models"));
		await expect(shared.getByText("Not chosen")).toBeVisible();
		shared.getByText(
			"No budget is set. Paid models are paused until an instance admin selects an amount or No limit.",
		);
		await expect(shared.queryByText("Set by an instance admin")).toBeNull();
		const alert = within(canvas.getByRole("status"));
		alert.getByText("No shared-model budget set");
		alert.getByText(
			"Paid shared models are paused until an instance admin sets a monthly budget or selects No limit for this workspace.",
		);
		await expect(canvas.queryByRole("button", { name: /budget/u })).toBeNull();
	},
});

export const SharedNoLimitNotChosenByPerson = meta.story({
	args: {
		report: {
			...capped,
			instanceMonthlyBudgetUsd: undefined,
			instanceBudgetChoice: "NO_LIMIT_NOT_CHOSEN_BY_PERSON",
		},
	},
	play: async ({ canvas }) => {
		const shared = within(await tileOf(canvas, "Shared models"));
		await expect(shared.getByText("No limit (inherited on upgrade)")).toBeVisible();
		shared.getByText(
			"An upgrade left this budget uncapped. An instance admin must confirm No limit or set an amount.",
		);
		await expect(canvas.queryByRole("status")).toBeNull();
	},
});

/** Nobody chose either purse in a closed month: the badges stay, and nothing asks for a choice there. */
export const NotChosenInPastMonth = meta.story({
	args: {
		month: LAST_MONTH,
		isCurrentMonth: false,
		report: {
			...withOwnProvider(usageReport(LAST_MONTH)),
			instanceMonthlyBudgetUsd: undefined,
			instanceBudgetChoice: "NOT_CHOSEN",
			ownProviderMonthlyBudgetUsd: undefined,
			ownProviderBudgetChoice: "NOT_CHOSEN",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Not chosen")).toHaveLength(2);
		await expect(canvas.queryByRole("status")).toBeNull();
		await expect(canvas.queryByRole("button", { name: /cap$/u })).toBeNull();
	},
});

export const ApproachingBothCaps = meta.story({
	args: {
		report: withMonthTotals(capped, { instanceTotalCostUsd: 22, ownProviderTotalCostUsd: 8.4 }),
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findAllByRole("status")).toHaveLength(2);
		await expect(
			within(await tileOf(canvas, "Shared models")).getByText("Near the budget"),
		).toBeVisible();
		await expect(
			within(await tileOf(canvas, "Own provider")).getByText("Near the cap"),
		).toBeVisible();
		await expect(within(await tileOf(canvas, "Own provider")).getByText("84% used")).toBeVisible();
	},
});

/** Two days into the month is too little pace to project a month end from. */
export const ApproachingWithoutProjection = meta.story({
	args: {
		now: dayOfMonth(STORY_MONTH, 2),
		report: withMonthTotals(capped, { ownProviderTotalCostUsd: 8.4 }),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status").textContent).not.toMatch(/At this pace/u);
	},
});

export const SpendAndBudgetOverTime = meta.story({
	args: {
		now: dayOfMonth(STORY_MONTH, 20),
		report: { ...capped, instanceMonthlyBudgetUsd: 16 },
		previous: withMonthTotals(usageReport(LAST_MONTH), { instanceTotalCostUsd: 10.36 }),
	},
	play: async ({ canvas, userEvent }) => {
		const trend = within(await tileOf(canvas, "Shared models"));
		await expect(await trend.findByText(/per day/u)).toBeVisible();
		await expect(
			trend.getByText(
				new RegExp(`could be reached by ${formatDayLabel(dayOfMonth(STORY_MONTH, 24))}`, "u"),
			),
		).toBeVisible();
		await expect(trend.getByText(/compared with \$10\.36 through the same day/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "All numbers" }));
		const daily = within(canvas.getByRole("table", { name: "AI spend by day" }));
		await expect(daily.getByRole("columnheader", { name: "Shared models to date" })).toBeVisible();
	},
});

export const OneMeasuredDayHasNoForecast = meta.story({
	args: {
		now: dayOfMonth(STORY_MONTH, 20),
		report: {
			...baseReport,
			instanceMonthlyBudgetUsd: 16,
			byDay: baseReport.byDay.slice(0, 1).map((row) => ({
				...row,
				instanceTotalCostUsd: baseReport.instanceTotalCostUsd,
			})),
		},
	},
	play: async ({ canvas }) => {
		const trend = within(await tileOf(canvas, "Shared models"));
		await expect(await trend.findByText(/Cumulative spend/u)).toBeVisible();
		await expect(trend.queryByText(/could be reached by/u)).toBeNull();
		await expect(canvas.getByRole("status").textContent).not.toMatch(/At this pace/u);
	},
});

export const ProviderCapUnenforceable = meta.story({
	args: {
		report: {
			...withMonthTotals(capped, { unpricedEventCount: 7 }),
			ownProviderBudgetVerdict: "UNVERIFIABLE",
			ownProviderPaused: true,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Your provider cap can’t be enforced");
		const own = within(await tileOf(canvas, "Own provider"));
		own.getByText("Paused");
		own.getByText("Unavailable cost");
	},
});

export const SharedBudgetUnverifiable = meta.story({
	args: {
		report: {
			...withMonthTotals(capped, { unpricedEventCount: 7 }),
			instanceBudgetVerdict: "UNVERIFIABLE",
			instancePaused: true,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Shared-model spend can’t be verified");
	},
});

export const BothCapsUnverifiable = meta.story({
	args: {
		report: {
			...withMonthTotals(capped, { unpricedEventCount: 7 }),
			instanceBudgetVerdict: "UNVERIFIABLE",
			instancePaused: true,
			ownProviderBudgetVerdict: "UNVERIFIABLE",
			ownProviderPaused: true,
			unpricedEventCount: 7,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Your provider cap can’t be enforced");
		canvas.getByText("Shared-model spend can’t be verified");
		canvas.getByText("7 runs have unavailable cost");
		const banners = canvas.getAllByRole("alert");
		await expect(banners).toHaveLength(2);
		for (const banner of banners) {
			await expect(banner).not.toHaveTextContent(/\b7\b/u);
			await expect(banner).toHaveTextContent("Rates may be missing or measurements unverified.");
		}
	},
});

export const BothPaused = meta.story({
	args: {
		report: {
			...withMonthTotals(capped, { instanceTotalCostUsd: 25.0142, ownProviderTotalCostUsd: 10.12 }),
			instanceBudgetVerdict: "EXHAUSTED",
			instancePaused: true,
			ownProviderBudgetVerdict: "EXHAUSTED",
			ownProviderPaused: true,
		},
	},
	play: async ({ canvas }) => {
		const own = await canvas.findByText("Provider spending cap reached");
		const shared = canvas.getByText("Shared-model budget reached");
		await expect(own.getBoundingClientRect().top).toBeLessThan(shared.getBoundingClientRect().top);
		await expect(within(await tileOf(canvas, "Shared models")).getByText("Paused")).toBeVisible();
		await expect(within(await tileOf(canvas, "Own provider")).getByText("Paused")).toBeVisible();
	},
});

/** A $0 cap is a supported state: nothing may run, and the meter reads full. */
export const ZeroProviderCap = meta.story({
	args: {
		report: {
			...withMonthTotals(capped, { ownProviderTotalCostUsd: 0 }),
			ownProviderMonthlyBudgetUsd: 0,
			ownProviderBudgetVerdict: "EXHAUSTED",
			ownProviderPaused: true,
		},
	},
	play: async ({ canvas }) => {
		const own = within(await tileOf(canvas, "Own provider"));
		own.getByText("100% used");
		own.getByText("Paused");
	},
});

export const ZeroProviderCapNotInUse = meta.story({
	args: {
		report: {
			...baseReport,
			ownProviderMonthlyBudgetUsd: 0,
			ownProviderBudgetVerdict: "EXHAUSTED",
			ownProviderPaused: true,
		},
	},
	play: async ({ canvas }) => {
		const own = within(await tileOf(canvas, "Own provider"));
		own.getByText(/^Work on a provider you connect in/u);
		await expect(canvas.queryByText("Provider spending cap reached")).toBeNull();
		await expect(canvas.queryByText("Paused")).toBeNull();
		await expect(canvas.queryByText(/^Near the /u)).toBeNull();
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(canvas.queryByRole("status")).toBeNull();
	},
});

export const RunsWithUnavailableCost = meta.story({
	args: {
		report: withMonthTotals(capped, { unpricedEventCount: 42 }),
	},
	play: async ({ canvas }) => {
		canvas.getByText("42 runs have unavailable cost");
	},
});

export const SingleRunWithUnavailableCost = meta.story({
	args: {
		report: withMonthTotals(capped, { unpricedEventCount: 1 }),
	},
	play: async ({ canvas }) => {
		canvas.getByText("1 run has unavailable cost");
	},
});

export const DisplayCurrency = meta.story({
	args: {
		report: { ...capped, fx: eurRate },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(FX_DISCLOSURE)).toBeVisible();
		// `≈` announces as "tilde operator" or is dropped, so every estimate carries a spoken label.
		await expect(canvas.getAllByLabelText(ESTIMATE_LABEL).length).toBeGreaterThan(0);
	},
});

/** A currency whose symbol is also the dollar sign has to be told apart by its code. */
export const DisplayCurrencyWithAmbiguousSymbol = meta.story({
	args: {
		report: {
			...capped,
			fx: { ...eurRate, currencyCode: "CAD", ratePerUsd: 1.3642 },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByLabelText(ESTIMATE_LABEL).length).toBeGreaterThan(0);
	},
});

export const DisplayCurrencyClosedMonth = meta.story({
	args: {
		month: LAST_MONTH,
		isCurrentMonth: false,
		report: {
			...withOwnProvider(usageReport(LAST_MONTH)),
			fx: { ...eurRate, ratePerUsd: 0.874312, rateDate: dayOfMonth(LAST_MONTH, 28) },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(FX_DISCLOSURE)).toBeVisible();
	},
});

/** A closed month never pauses anything and offers no cap editor: caps apply from today. */
export const PastMonth = meta.story({
	args: {
		month: LAST_MONTH,
		isCurrentMonth: false,
		report: {
			...withMonthTotals(withOwnProvider(usageReport(LAST_MONTH)), {
				instanceTotalCostUsd: 25.0142,
			}),
			instanceBudgetVerdict: "EXHAUSTED",
		},
	},
	play: async ({ canvas }) => {
		await canvas.findByRole("region", { name: `Spend in ${formatMonthLabel(LAST_MONTH)}` });
		await expect(canvas.queryByText("Paused")).toBeNull();
		await expect(canvas.queryByRole("button", { name: /^(?:Change|Set) cap$/u })).toBeNull();
		await expect(canvas.queryByRole("alert")).toBeNull();
		canvas.getByText(
			"A cap applies from the moment it is saved, not to the month you are reading. Step forward to this month to change it.",
		);
	},
});

export const NoDailyBreakdown = meta.story({
	args: {
		report: { ...capped, byDay: [] },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "All numbers" }));
		await expect(await canvas.findByText("No daily breakdown yet")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: {
		report: {
			...baseReport,
			instanceTotalCostUsd: 0,
			ownProviderTotalCostUsd: 0,
			byJobType: [],
			byDay: [],
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText(/^No AI usage in /u);
		canvas.getByRole("link", { name: "Open AI models" });
	},
});

export const Dark = meta.story({
	args: {
		report: {
			...withMonthTotals(capped, {
				instanceTotalCostUsd: 25.0142,
				unpricedEventCount: 7,
			}),
			instanceBudgetVerdict: "EXHAUSTED",
			instancePaused: true,
			ownProviderBudgetVerdict: "UNVERIFIABLE",
			ownProviderPaused: true,
		},
	},
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("progressbar", { name: "Shared-model budget used" }),
		).toBeVisible();
		await expect(within(await tileOf(canvas, "Shared models")).getByText("Paused")).toBeVisible();
		const own = within(await tileOf(canvas, "Own provider"));
		await expect(own.getByText("Paused")).toBeVisible();
		await expect(own.getByText("Unavailable cost")).toBeVisible();
	},
});
