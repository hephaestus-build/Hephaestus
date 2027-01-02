import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { OrganizationBudget } from "./OrganizationBudget";

const budget = {
	monthlyBudgetUsd: 200,
	confirmedCostUsd: 37,
	unmeasured: { calls: 1, upperBoundUsd: 3 },
	unknown: false,
	paused: false,
	resetsAt: new Date("2026-08-01T00:00:00Z"),
};

const meta = preview.meta({
	component: OrganizationBudget,
	args: {
		state: { status: "ready", budget },
		editing: false,
		pending: false,
		onEdit: fn(),
		onSubmit: fn(),
	},
});

export const Limited = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("$200 per month")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Change organization limit" }));
		await expect(args.onEdit).toHaveBeenCalledWith(true);
	},
});
export const NoLimit = meta.story({
	args: { state: { status: "ready", budget: { ...budget, monthlyBudgetUsd: undefined } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Set organization limit" })).toBeVisible();
	},
});
export const Paused = meta.story({
	args: {
		state: { status: "ready", budget: { ...budget, monthlyBudgetUsd: 0, paused: true } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Paid models are paused/u)).toBeVisible();
	},
});
export const UnknownCost = meta.story({
	args: { state: { status: "ready", budget: { ...budget, unknown: true } } },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: new Error("Offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the organization limit")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /organization limit/u })).toBeNull();
	},
});
export const Saving = meta.story({ args: { pending: true, editing: true } });
export const Refused = meta.story({
	args: { editing: true, serverError: "Choose a smaller amount." },
});
export const RemoveLimit = meta.story({
	args: { editing: true },
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("button", { name: "No limit" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(null);
	},
});
