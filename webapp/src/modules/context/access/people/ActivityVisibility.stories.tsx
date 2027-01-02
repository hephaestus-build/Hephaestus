import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ActivityVisibility } from "./ActivityVisibility";

const meta = preview.meta({
	component: ActivityVisibility,
	args: { name: "Platform", hidden: false, onChange: fn() },
});

export const Shown = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByText("Shown in workspace activity")).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "Hide Platform from workspace activity" }),
		);
		await expect(args.onChange).toHaveBeenCalledWith(true);
	},
});

export const Hidden = meta.story({
	args: { hidden: true },
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByText("Hidden from workspace activity")).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "Show Platform in workspace activity" }),
		);
		await expect(args.onChange).toHaveBeenCalledWith(false);
	},
});

/** An instance admin without an admin role here reads that the person is hidden, and changes nothing. */
export const HiddenWithoutControl = meta.story({
	args: { name: "Ada Lindqvist", hidden: true, onChange: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hidden from workspace activity")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Pending = meta.story({ args: { pending: true } });
