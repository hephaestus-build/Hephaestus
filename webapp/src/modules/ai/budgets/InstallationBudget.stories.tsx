import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { InstallationBudget } from "./InstallationBudget";

const unmeasured = { calls: 1, upperBoundUsd: 3 };
const installation = {
	choice: "ADMIN",
	confirmedCostUsd: 37,
	monthlyBudgetUsd: 50,
	unknown: false,
	unmeasured,
} as const;

const meta = preview.meta({
	component: InstallationBudget,
	args: {
		installation,
		organizations: [{ organizationId: 42, confirmedCostUsd: 35, unmeasured, unknown: false }],
		current: true,
		editing: false,
		pending: false,
		onEdit: fn(),
		onClear: fn(),
		onSubmit: fn(),
	},
});

export const Limited = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText(/including questions outside a workspace\./u)).toBeVisible();
		await userEvent.click(canvas.getByText("Costs by organization"));
		await expect(canvas.getByText("Organization 42")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Change installation budget" }));
		await expect(args.onEdit).toHaveBeenCalledWith(true);
	},
});
export const NoSpending = meta.story({
	args: {
		organizations: [],
		installation: {
			choice: "NOT_CHOSEN",
			confirmedCostUsd: 0,
			unmeasured: { calls: 0, upperBoundUsd: 0 },
			unknown: false,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Clear choice" })).toBeNull();
	},
});
export const Paused = meta.story({
	args: { installation: { ...installation, monthlyBudgetUsd: 0 } },
});
export const UnknownCost = meta.story({
	args: { installation: { ...installation, unknown: true } },
});
export const NoLimit = meta.story({
	args: { installation: { ...installation, monthlyBudgetUsd: undefined } },
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Clear choice" }));
		await expect(args.onClear).toHaveBeenCalledOnce();
	},
});
export const PastMonth = meta.story({
	args: { current: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
export const Saving = meta.story({ args: { pending: true, editing: true } });
export const Refused = meta.story({
	args: { editing: true, serverError: "Choose a smaller amount." },
});
export const ChooseNoLimit = meta.story({
	args: { editing: true },
	play: async ({ args, userEvent }) => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("button", { name: "No limit" }));
		await expect(args.onSubmit).toHaveBeenCalledWith(null);
	},
});
