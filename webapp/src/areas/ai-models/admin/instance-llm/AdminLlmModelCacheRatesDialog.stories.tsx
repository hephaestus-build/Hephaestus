import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { LlmModelPrice } from "@/api/types.gen";
import { expectDialogFitsViewport } from "@/stories/reflow";

import { AdminLlmModelCacheRatesDialog } from "./AdminLlmModelCacheRatesDialog";

const current: LlmModelPrice = {
	id: 32,
	pricingMode: "PRICED",
	per1mInputUsd: 3,
	per1mOutputUsd: 15,
	currency: "USD",
	effectiveFrom: new Date("2026-07-01T10:00:00Z"),
};

const past: LlmModelPrice = {
	...current,
	id: 31,
	per1mInputUsd: 2.5,
	per1mCacheReadUsd: 0.25,
	effectiveFrom: new Date("2026-05-01T10:00:00Z"),
	effectiveTo: new Date("2026-07-01T10:00:00Z"),
};

const meta = preview.meta({
	component: AdminLlmModelCacheRatesDialog,
	render: renderDialog(AdminLlmModelCacheRatesDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		onOpenChange: fn(),
		model: { id: 7, displayName: "GPT-5" },
		prices: { status: "ready", prices: [current, past], total: 2 },
		savingPriceIds: new Set<number>(),
		onSave: fn(),
	},
});

/** The current price lacks both rates, and an earlier one lacks only the rate for cache writes. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog", { name: "Missing cache rates for GPT-5" });
		const earlier = within(dialog).getByRole("group", { name: "1 May 2026 to 1 July 2026" });
		await expect(within(earlier).queryByLabelText("Cache read (USD)")).not.toBeInTheDocument();
		await userEvent.type(within(earlier).getByLabelText("Cache write (USD)"), "3.75");
		await userEvent.click(within(earlier).getByRole("button", { name: "Save rates" }));
		await expect(args.onSave).toHaveBeenCalledWith(past, { per1mCacheWriteUsd: 3.75 });
	},
});

/** Save without a rate sends nothing and says what to do. */
export const NothingEntered = meta.story({
	args: { prices: { status: "ready", prices: [current], total: 1 } },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Save rates" }));
		await expect(within(dialog).getByLabelText("Cache read (USD)")).toHaveAccessibleDescription(
			"Enter at least one rate.",
		);
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

export const Saving = meta.story({
	args: { savingPriceIds: new Set([32]) },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		const saving = within(dialog).getByRole("group", { name: /^Current price/u });
		await userEvent.type(within(saving).getByLabelText("Cache read (USD)"), "0.3");
		await userEvent.click(within(saving).getByRole("button", { name: /Save rates/u }));
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { prices: { status: "loading" } },
	play: async () => {
		await expect(
			await screen.findByRole("group", { name: "Loading prices", busy: true }),
		).toBeVisible();
	},
});

export const Complete = meta.story({
	args: { prices: { status: "ready", prices: [], total: 0 } },
	play: async () => {
		await expect(await screen.findByText("All prices include cache rates.")).toBeVisible();
	},
});

export const LoadFailed = meta.story({
	args: {
		prices: {
			status: "error",
			error: { status: 503, detail: "The prices are temporarily unavailable." },
			onRetry: fn(),
			pending: false,
		},
	},
	play: async () => {
		await expect(await screen.findByText("We could not load the prices")).toBeVisible();
	},
});

/** More prices lack a rate than one read lists. */
export const MoreThanListed = meta.story({
	args: { prices: { status: "ready", prices: [current, past], total: 5 } },
	play: async () => {
		await expect(await screen.findByText(/These are the 2 newest of 5 prices/u)).toBeVisible();
	},
});

/** At the WCAG 2.2 SC 1.4.10 reflow width (320 px), the dialog stays inside the viewport. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await screen.findByRole("dialog");
		await expectDialogFitsViewport();
	},
});
