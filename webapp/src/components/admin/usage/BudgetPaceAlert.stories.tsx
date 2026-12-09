import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { FxRateInfo } from "@tumaet/hephaestus-sdk/generated/types.gen";

import { BudgetPaceAlert } from "./BudgetPaceAlert";

const eur: FxRateInfo = {
	currencyCode: "EUR",
	ratePerUsd: 0.88,
	rateDate: new Date("2026-07-24"),
	source: "ECB",
};

/** Both consoles render it, so only the subject of the sentence changes — never the figures. */
const meta = preview.meta({
	component: BudgetPaceAlert,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		purse: "OWN_PROVIDER",
		subjectName: null,
		percent: 84,
		spendUsd: 42,
		capUsd: 50,
		projection: {
			projectedMonthEndUsd: 62.4,
			reachedOn: new Date(Date.UTC(2026, 6, 27)),
		},
		fx: eur,
	},
});

export const OwnProviderCap = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/You’ve used 84% of your provider cap/u)).toBeVisible();
	},
});

export const NamedSubject = meta.story({
	args: { subjectName: "Acme" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/Acme has used 84% of its provider cap/u)).toBeVisible();
	},
});

export const SharedModelBudget = meta.story({
	args: { purse: "SHARED", subjectName: "Acme" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/shared-model budget/u)).toBeVisible();
	},
});

/** A projection is withheld rather than guessed; the share consumed is still reported. */
export const NoProjection = meta.story({
	args: { projection: null },
});

export const PaceStaysUnderCap = meta.story({
	args: { projection: { projectedMonthEndUsd: 47.5, reachedOn: null } },
});

export const UsdOnly = meta.story({
	args: { fx: null },
});

export const AtTheCap = meta.story({
	args: {
		percent: 100,
		spendUsd: 50,
		projection: { projectedMonthEndUsd: 74, reachedOn: new Date(Date.UTC(2026, 6, 22)) },
	},
});
