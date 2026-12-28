import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { AdminWorkspaceLlmUsage } from "@/api/types.gen";
import { expectNoPageOverflow, expectTargetSize } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { STORY_NOW } from "@/stories/story-clock";

import { AdminInstanceLlmUsageTable } from "./AdminInstanceLlmUsageTable";
import { STORY_MONTH } from "./fixtures";

const FX_DISCLOSURE = /reference rate published on/u;

const pausedOnSharedBudget: AdminWorkspaceLlmUsage = {
	workspaceSlug: "example-workspace",
	displayName: "Example Workspace",
	instanceMonthlyBudgetUsd: 25,
	instanceTotalCostUsd: 25.0142,
	instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
	instanceBudgetChoice: "LIMIT",
	ownProviderBudgetChoice: "LIMIT",
	instanceBudgetVerdict: "EXHAUSTED",
	instancePaused: true,
	ownProviderMonthlyBudgetUsd: 40,
	ownProviderTotalCostUsd: 6.5,
	ownProviderBudgetVerdict: "WITHIN",
	ownProviderPaused: false,
	ownProviderInUse: true,
	events: 118,
};

const nearingItsOwnProviderCap: AdminWorkspaceLlmUsage = {
	workspaceSlug: "hephaestus-dev",
	displayName: "Hephaestus Dev",
	instanceMonthlyBudgetUsd: 100,
	instanceTotalCostUsd: 13.4821,
	instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
	instanceBudgetChoice: "LIMIT",
	ownProviderBudgetChoice: "LIMIT",
	instanceBudgetVerdict: "WITHIN",
	instancePaused: false,
	ownProviderMonthlyBudgetUsd: 25,
	ownProviderTotalCostUsd: 21.4,
	ownProviderBudgetVerdict: "WITHIN",
	ownProviderPaused: false,
	ownProviderInUse: true,
	events: 74,
};

const sharedBudgetOnlyUnverifiable: AdminWorkspaceLlmUsage = {
	workspaceSlug: "launchpad",
	displayName: "Launchpad",
	instanceMonthlyBudgetUsd: 50,
	instanceTotalCostUsd: 38.2,
	instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
	instanceBudgetChoice: "LIMIT",
	ownProviderBudgetChoice: "NO_LIMIT",
	instanceBudgetVerdict: "UNVERIFIABLE",
	instancePaused: true,
	ownProviderTotalCostUsd: 0,
	ownProviderInUse: false,
	events: 22,
	ownProviderBudgetVerdict: "WITHIN",
	ownProviderPaused: false,
};

const uncapped: AdminWorkspaceLlmUsage = {
	workspaceSlug: "sandbox",
	displayName: "Sandbox",
	instanceTotalCostUsd: 0.42,
	instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
	instanceBudgetChoice: "NO_LIMIT",
	ownProviderBudgetChoice: "NO_LIMIT",
	instanceBudgetVerdict: "WITHIN",
	ownProviderTotalCostUsd: 0,
	ownProviderInUse: false,
	events: 3,
	ownProviderBudgetVerdict: "WITHIN",
	ownProviderPaused: false,
	instancePaused: false,
};

const uncappedUnpriced: AdminWorkspaceLlmUsage = {
	...uncapped,
	workspaceSlug: "workbench",
	displayName: "Workbench",
	instanceTotalCostUsd: 0,
	instanceBudgetVerdict: "UNVERIFIABLE",
	events: 6,
};

/** Made after the upgrade: nobody has chosen its shared-model budget yet. */
const budgetNotChosen: AdminWorkspaceLlmUsage = {
	...uncapped,
	workspaceSlug: "fresh-start",
	displayName: "Fresh Start",
	instanceTotalCostUsd: 0,
	instanceBudgetChoice: "NOT_CHOSEN",
	events: 0,
};

/** The upgrade kept its shared-model budget without a limit; its own provider came later, unchosen. */
const keptByTheUpgrade: AdminWorkspaceLlmUsage = {
	...uncapped,
	workspaceSlug: "legacy-lab",
	displayName: "Legacy Lab",
	instanceBudgetChoice: "NO_LIMIT_NOT_CHOSEN_BY_PERSON",
	ownProviderInUse: true,
	ownProviderBudgetChoice: "NOT_CHOSEN",
	ownProviderTotalCostUsd: 1.2,
};

const pausedOnItsOwnProviderCap: AdminWorkspaceLlmUsage = {
	workspaceSlug: "atelier",
	displayName: "Atelier",
	instanceTotalCostUsd: 0,
	instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
	ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
	instanceBudgetChoice: "NO_LIMIT",
	ownProviderBudgetChoice: "LIMIT",
	instanceBudgetVerdict: "WITHIN",
	ownProviderMonthlyBudgetUsd: 12,
	ownProviderTotalCostUsd: 12.4,
	ownProviderBudgetVerdict: "EXHAUSTED",
	ownProviderPaused: true,
	ownProviderInUse: true,
	events: 40,
	instancePaused: false,
};

const rows: AdminWorkspaceLlmUsage[] = [
	pausedOnSharedBudget,
	nearingItsOwnProviderCap,
	sharedBudgetOnlyUnverifiable,
	uncapped,
	uncappedUnpriced,
	pausedOnItsOwnProviderCap,
];

const thirtyWorkspaces: AdminWorkspaceLlmUsage[] = Array.from({ length: 30 }, (_, index) => {
	const number = String(index + 1).padStart(2, "0");
	return {
		...uncapped,
		workspaceSlug: `team-${number}`,
		displayName: `Team ${number}`,
		instanceTotalCostUsd: index + 1,
		events: (index + 1) * 3,
	};
});

async function workspaceNames(canvas: StoryContext["canvas"]): Promise<string[]> {
	const table = await canvas.findByRole("table", { name: /^Per-workspace AI spend/u });
	return within(table)
		.getAllByRole("row")
		.slice(2)
		.map((row) => within(row).getAllByRole("cell")[0]?.querySelector("div")?.textContent ?? "");
}

const meta = preview.meta({
	component: AdminInstanceLlmUsageTable,
	parameters: { layout: "padded" },
	render: (args) => (
		<StatefulPatch initial={args.view}>
			{(view, patch) => (
				<AdminInstanceLlmUsageTable
					{...args}
					view={view}
					onViewChange={(next) => {
						args.onViewChange(next);
						patch(next);
					}}
				/>
			)}
		</StatefulPatch>
	),
	args: {
		view: { q: "", sort: "sharedSpend", desc: true, page: 0 },
		onViewChange: fn(),
		usage: { status: "ready", rows },
		month: STORY_MONTH,
		asOf: STORY_NOW,
		isCurrentMonth: true,
		fx: undefined,
		workspaceLink: (slug) => ({
			to: "/admin/workspaces/$workspaceId",
			params: { workspaceId: String(rows.findIndex((row) => row.workspaceSlug === slug) + 1) },
		}),
		onEditSharedModelBudget: fn(),
	},
});

function capCellOf(
	canvas: StoryContext["canvas"],
	displayName: string,
	purse: "SHARED" | "OWN_PROVIDER",
): HTMLElement {
	const row = canvas.getByRole("row", { name: new RegExp(`^${displayName}`, "u") });
	const cell = within(row).getAllByRole("cell")[purse === "SHARED" ? 2 : 4];
	if (cell == null) {
		throw new Error(`The row of ${displayName} has no ${purse} cap cell.`);
	}
	return cell;
}

function sharedBudgetCellOf(canvas: StoryContext["canvas"], displayName: string): HTMLElement {
	return capCellOf(canvas, displayName, "SHARED");
}

export const AllCapCombinationsInUsd = meta.story({
	play: async ({ canvas }) => {
		await expect(await workspaceNames(canvas)).toStrictEqual([
			"Launchpad",
			"Example Workspace",
			"Hephaestus Dev",
			"Sandbox",
			"Atelier",
			"Workbench",
		]);
		await expect(canvas.queryByText(FX_DISCLOSURE)).toBeNull();
		const launchpad = within(sharedBudgetCellOf(canvas, "Launchpad"));
		await expect(launchpad.getByText("Paused")).toBeVisible();
		await expect(launchpad.getByText("Unavailable cost")).toBeVisible();
		const workbench = sharedBudgetCellOf(canvas, "Workbench");
		await expect(workbench.textContent).toBe("No limitUnavailable cost");
		await expect(within(workbench).getByText("Unavailable cost")).toBeVisible();
		await expect(canvas.queryByRole("columnheader", { name: "Status" })).toBeNull();
		for (const [workspace, action] of [
			["Launchpad", "Change budget"],
			["Sandbox", "Change budget"],
		] as const) {
			const button = canvas.getByRole("button", {
				name: `${action} for ${workspace} (shared models)`,
			});
			await expect(button).toHaveTextContent(new RegExp(`^${action}$`, "u"));
		}
		// WCAG 2.2 SC 2.5.8: a header line box leaves these triggers under 24 px, and the Spacing
		// exception would rest on column widths nothing here controls, so they carry their own size.
		for (const name of ["Budget (Shared models)", "Cap (Own provider)"]) {
			const header = canvas.getByRole("columnheader", { name });
			await expectTargetSize(within(header).getByRole("button"));
		}
	},
});

/** The spend column shows each purse's unmeasured calls apart from its spend, at their upper bound. */
export const UnmeasuredCalls = meta.story({
	args: {
		usage: {
			status: "ready",
			rows: [
				{
					...nearingItsOwnProviderCap,
					instanceUnmeasured: { calls: 2, upperBoundUsd: 1.5 },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		const row = within(await canvas.findByRole("row", { name: /^Hephaestus Dev/u }));
		await expect(row.getByText("$13.48")).toBeVisible();
		await expect(
			row.getByText("Up to $1.50 more from 2 calls whose usage was not measured"),
		).toBeVisible();
		await expect(row.queryAllByText(/whose usage was not measured$/u)).toHaveLength(1);
		await expect(row.queryByText(/at this pace by month end/u)).toBeNull();
	},
});

const seminar = {
	...uncapped,
	workspaceSlug: "thesis-seminar",
	displayName: "Thesis Seminar",
	instanceBudgetChoice: "LIMIT",
	instanceMonthlyBudgetUsd: 10,
	instanceTotalCostUsd: 8,
	events: 27,
} satisfies AdminWorkspaceLlmUsage;

const july = `${new Date(STORY_NOW).getUTCFullYear()}-07`;

/** The next budget to check belongs to a smaller workspace than the biggest spender. */
export const NextSharedBudget = meta.story({
	args: {
		asOf: Date.parse(`${july}-10T12:00:00Z`),
		month: july,
		usage: {
			status: "ready",
			rows: [seminar, { ...nearingItsOwnProviderCap, instanceTotalCostUsd: 32 }],
		},
		workspaceLink: (slug) => ({
			to: "/admin/workspaces/$workspaceId",
			params: { workspaceId: slug === seminar.workspaceSlug ? "7" : "2" },
			search: { month: july },
			hash: "usage-details",
		}),
	},
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByText(/could reach \$10 around 13 July/u)).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "Thesis Seminar usage details" }),
		).toHaveAttribute("href", `/admin/workspaces/7?month=${args.month}#usage-details`);
		await expect(
			within(sharedBudgetCellOf(canvas, "Hephaestus Dev")).getByText(
				"$99.20 at this pace by month end",
			),
		).toBeVisible();
		await userEvent.type(canvas.getByLabelText("Search workspaces"), "Thesis");
		await expect(await workspaceNames(canvas)).toStrictEqual(["Thesis Seminar"]);
		await expect(canvas.getByText("20% of confirmed spend")).toBeVisible();
		await expect(canvas.getByText("$24.80 at this pace by month end")).toBeVisible();
		await expect(canvas.queryByText("Paused")).toBeNull();
		await userEvent.click(
			canvas.getByRole("button", { name: "Change budget for Thesis Seminar (shared models)" }),
		);
		await expect(args.onEditSharedModelBudget).toHaveBeenCalledWith(seminar);
		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(canvas.getByText("80% of confirmed spend")).toBeVisible();
	},
});

/** A single call, a pause or an unknown cost makes a projection unreliable. */
export const NoReliablePace = meta.story({
	args: {
		asOf: Date.parse(`${july}-10T12:00:00Z`),
		month: july,
		usage: {
			status: "ready",
			rows: [
				{ ...seminar, events: 1 },
				{ ...nearingItsOwnProviderCap, instancePaused: true },
				{ ...sharedBudgetOnlyUnverifiable, instancePaused: false },
			],
		},
		workspaceLink: () => undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unavailable cost")).toBeVisible();
		await expect(canvas.getByText("Paused")).toBeVisible();
		await expect(canvas.queryByText(/at this pace by month end/u)).toBeNull();
		await expect(canvas.queryByText("Next shared-model budget at risk")).toBeNull();
	},
});

export const EarlyInMonth = meta.story({
	args: {
		asOf: Date.parse(`${STORY_MONTH}-02T12:00:00Z`),
		usage: { status: "ready", rows: [seminar, pausedOnSharedBudget] },
		workspaceLink: () => undefined,
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Near the budget")).toBeVisible();
		await expect(canvas.queryByText(/at this pace by month end/u)).toBeNull();
		await expect(canvas.queryByText("Next shared-model budget at risk")).toBeNull();
		await expectNoPageOverflow();
	},
});

/**
 * Each budget that no person chose names its state in the cap cell, and its row offers Choose. A person's
 * No limit reads as words, and a provider that is not in use as a dash.
 */
export const BudgetsNobodyChose = meta.story({
	args: { usage: { status: "ready", rows: [budgetNotChosen, keptByTheUpgrade, uncapped] } },
	play: async ({ canvas }) => {
		await canvas.findByRole("table", { name: /^Per-workspace AI spend/u });
		for (const [workspace, shared, own, action] of [
			["Fresh Start", "Not chosen", "—", "Choose budget"],
			["Legacy Lab", "No limit (not chosen by a person)", "Not chosen", "Choose budget"],
			["Sandbox", "No limit", "—", "Change budget"],
		] as const) {
			await expect(capCellOf(canvas, workspace, "SHARED").textContent).toBe(shared);
			await expect(capCellOf(canvas, workspace, "OWN_PROVIDER").textContent).toBe(own);
			await expect(
				canvas.getByRole("button", { name: `${action} for ${workspace} (shared models)` }),
			).toBeVisible();
		}
		const badge = within(capCellOf(canvas, "Legacy Lab", "SHARED")).getByText(
			"No limit (not chosen by a person)",
		);
		await expect(badge.scrollWidth).toBeLessThanOrEqual(badge.clientWidth);
	},
});

export const FirstPage = meta.story({
	args: { usage: { status: "ready", rows: thirtyWorkspaces } },
	play: async ({ canvas, userEvent }) => {
		await expect(await workspaceNames(canvas)).toHaveLength(25);
		await userEvent.click(canvas.getByRole("button", { name: "Go to page 2" }));
		await expect(await canvas.findByRole("button", { name: "Go to page 2" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(await workspaceNames(canvas)).toStrictEqual([
			"Team 05",
			"Team 04",
			"Team 03",
			"Team 02",
			"Team 01",
		]);
	},
});

export const FilteredByName = meta.story({
	args: { usage: { status: "ready", rows: thirtyWorkspaces } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(await canvas.findByLabelText("Search workspaces"), "Team 2");
		await expect(await workspaceNames(canvas)).toHaveLength(10);
		await expect(canvas.queryByRole("navigation", { name: /pagination/iu })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(await workspaceNames(canvas)).toHaveLength(25);
	},
});

export const LongSearch = meta.story({
	args: { usage: { status: "ready", rows: thirtyWorkspaces } },
	play: async ({ canvas, userEvent }) => {
		const search = await canvas.findByLabelText("Search workspaces");
		await userEvent.click(search);
		await userEvent.paste("x".repeat(250));
		await expect(search).toHaveValue("x".repeat(200));
		await expect(await canvas.findByText("No workspaces match your search")).toBeVisible();
	},
});

export const SortByName = meta.story({
	play: async ({ canvas, userEvent }) => {
		const headers = await canvas.findAllByRole("columnheader");
		const groups = headers.filter((header) => header.getAttribute("colspan") === "2");
		await expect(groups.map((group) => group.getAttribute("scope"))).toStrictEqual(["col", "col"]);
		await expect(groups.some((group) => group.hasAttribute("aria-sort"))).toBe(false);

		const name = canvas.getByRole("columnheader", { name: "Workspace" });
		await userEvent.click(within(name).getByRole("button", { name: "Workspace" }));
		await expect(name).toHaveAttribute("aria-sort", "ascending");
		const [first] = await workspaceNames(canvas);
		await expect(first).toBe("Atelier");
	},
});

export const SharedModelsOnly = meta.story({
	args: { usage: { status: "ready", rows: [uncapped, sharedBudgetOnlyUnverifiable] } },
	play: async ({ canvas }) => {
		await canvas.findByRole("table", { name: /^Per-workspace AI spend/u });
		await expect(canvas.queryByRole("columnheader", { name: "Own provider" })).toBeNull();
	},
});

export const DisplayCurrencyThisMonth = meta.story({
	args: {
		fx: {
			currencyCode: "EUR",
			ratePerUsd: 0.878966,
			rateDate: new Date("2026-07-24T00:00:00.000Z"),
			source: "ECB",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(FX_DISCLOSURE)).toBeVisible();
		canvas.getByLabelText("about 21.99 euros");
	},
});

/** The state a binary in-budget pill could never show, and the one an admin can still act on. */
export const NearCap = meta.story({
	args: {
		usage: {
			status: "ready",
			rows: [
				{
					workspaceSlug: "close-call",
					displayName: "Close Call",
					instanceMonthlyBudgetUsd: 50,
					instanceTotalCostUsd: 41,
					instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
					ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
					instanceBudgetChoice: "LIMIT",
					ownProviderBudgetChoice: "LIMIT",
					instanceBudgetVerdict: "WITHIN",
					instancePaused: false,
					ownProviderMonthlyBudgetUsd: 30,
					ownProviderTotalCostUsd: 27.6,
					ownProviderBudgetVerdict: "WITHIN",
					ownProviderPaused: false,
					ownProviderInUse: true,
					events: 210,
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await canvas.findByRole("table", { name: /^Per-workspace AI spend/u });
		for (const [meter, badge] of [
			["Shared-model budget used by Close Call", "Near the budget"],
			["Provider cap used by Close Call", "Near the cap"],
		] as const) {
			const cell = canvas.getByRole("progressbar", { name: meter }).closest("td");
			await expect(cell).not.toBeNull();
			const label = within(cell ?? document.body).getByText(badge);
			await expect(label).toBeVisible();
			await expect(label.scrollWidth).toBeLessThanOrEqual(label.clientWidth);
		}
	},
});

export const PausedByBothCaps = meta.story({
	args: {
		usage: {
			status: "ready",
			rows: [
				{
					workspaceSlug: "full-stop",
					displayName: "Full Stop",
					instanceMonthlyBudgetUsd: 20,
					instanceTotalCostUsd: 20.5,
					instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
					ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
					instanceBudgetChoice: "LIMIT",
					ownProviderBudgetChoice: "LIMIT",
					instanceBudgetVerdict: "EXHAUSTED",
					instancePaused: true,
					ownProviderMonthlyBudgetUsd: 15,
					ownProviderTotalCostUsd: 15,
					ownProviderBudgetVerdict: "EXHAUSTED",
					ownProviderPaused: true,
					ownProviderInUse: true,
					events: 96,
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findAllByText("Paused")).toHaveLength(2);
	},
});

/** A $0 budget is a supported state: 100% used and paused immediately, not "no budget". */
export const ZeroInstanceCap = meta.story({
	args: {
		usage: {
			status: "ready",
			rows: [
				{
					workspaceSlug: "frozen",
					displayName: "Frozen",
					instanceMonthlyBudgetUsd: 0,
					instanceTotalCostUsd: 0,
					instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
					ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
					instanceBudgetChoice: "LIMIT",
					ownProviderBudgetChoice: "NO_LIMIT",
					instanceBudgetVerdict: "EXHAUSTED",
					instancePaused: true,
					ownProviderTotalCostUsd: 0,
					ownProviderBudgetVerdict: "WITHIN",
					ownProviderPaused: false,
					ownProviderInUse: false,
					events: 0,
				},
			],
		},
	},
});

export const NoProviderCapsSet = meta.story({
	args: {
		usage: {
			status: "ready",
			rows: rows.map((row) => ({
				...row,
				ownProviderMonthlyBudgetUsd: undefined,
				ownProviderBudgetVerdict: "WITHIN" as const,
				ownProviderPaused: false,
			})),
		},
	},
});

/**
 * Only the current limit is known. A past month has neither a comparison nor an editor.
 */
export const PastMonth = meta.story({
	args: {
		isCurrentMonth: false,
		fx: {
			currencyCode: "EUR",
			ratePerUsd: 0.874312,
			rateDate: new Date("2026-06-30T00:00:00.000Z"),
			source: "ECB",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/at this pace by month end/u)).toBeNull();
		await expect(canvas.queryByRole("progressbar")).toBeNull();
		await expect(canvas.queryByText(/% used/u)).toBeNull();
		await expect(canvas.queryByRole("button", { name: /budget for/u })).toBeNull();
		await expect(canvas.getByRole("link", { name: "Example Workspace" })).toHaveAttribute(
			"href",
			"/admin/workspaces/1",
		);
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await canvas.findByRole("table", { name: /^Per-workspace AI spend/u });
		await expect(
			within(sharedBudgetCellOf(canvas, "Example Workspace")).getByText("Paused"),
		).toBeVisible();
		await expect(
			within(sharedBudgetCellOf(canvas, "Launchpad")).getByText("Unavailable cost"),
		).toBeVisible();
		await expect(
			within(
				canvas
					.getByRole("progressbar", { name: "Provider cap used by Hephaestus Dev" })
					.closest("td") ?? document.body,
			).getByText("Near the cap"),
		).toBeVisible();
		await expect(
			within(sharedBudgetCellOf(canvas, "Workbench")).getByText("Unavailable cost"),
		).toBeVisible();
	},
});

/** The rate belongs to the month, so it survives a month with no rows to read it off. */
export const Empty = meta.story({
	args: {
		usage: { status: "ready", rows: [] },
		fx: {
			currencyCode: "EUR",
			ratePerUsd: 0.878966,
			rateDate: new Date("2026-07-24T00:00:00.000Z"),
			source: "ECB",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No workspaces on this instance yet")).toBeVisible();
		await expect(canvas.queryByText(FX_DISCLOSURE)).toBeNull();
	},
});

export const Loading = meta.story({
	args: { usage: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("table", {
				name: "Per-workspace AI spend for the selected month",
				busy: true,
			}),
		).toBeVisible();
	},
});

/** A 5xx is retryable, so the alert offers a Retry; the 403 story is the contrast. */
export const RetryableServerError = meta.story({
	args: {
		usage: {
			status: "error",
			pending: false,
			onRetry: fn(),
			error: { status: 500, detail: "We could not roll up AI usage." },
		},
	},
});

export const ForbiddenError = meta.story({
	args: {
		usage: {
			status: "error",
			pending: false,
			onRetry: fn(),
			error: { status: 403, detail: "Instance admin access is required." },
		},
	},
});
