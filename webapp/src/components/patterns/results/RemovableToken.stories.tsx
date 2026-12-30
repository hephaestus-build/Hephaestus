import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { RemovableToken } from "./RemovableToken";

const meta = preview.meta({
	component: RemovableToken,
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" } },
	args: {
		label: "Work: Pull requests and merge requests",
		removeLabel: "Clear work filter",
		onRemove: fn(),
	},
});

export const SharedWorkFilter = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		const text = canvas.getByText(args.label);
		await expect(text.scrollWidth).toBeLessThanOrEqual(text.clientWidth);
		await expect(text.scrollHeight).toBeLessThanOrEqual(text.clientHeight);
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("button", { name: args.removeLabel }));
		await expect(args.onRemove).toHaveBeenCalledOnce();
	},
});

export const UnbrokenName = meta.story({
	args: { label: "research".repeat(30), removeLabel: "Remove repository" },
	play: async ({ canvas, args, userEvent }) => {
		const text = canvas.getByText(args.label);
		const remove = canvas.getByRole("button", { name: args.removeLabel });
		await expect(text.scrollWidth).toBeLessThanOrEqual(text.clientWidth);
		await expect(text.getBoundingClientRect().right).toBeLessThanOrEqual(
			remove.getBoundingClientRect().left,
		);
		await expect(remove.getBoundingClientRect().width).toBeGreaterThanOrEqual(24);
		await expectNoPageOverflow();
		await userEvent.click(remove);
		await expect(args.onRemove).toHaveBeenCalledOnce();
	},
});

export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("button", { name: args.removeLabel })).toBeDisabled();
	},
});

export const FormattedName = meta.story({
	args: {
		label: "Grace Hopper",
		content: <strong>Grace Hopper</strong>,
		removeLabel: "Remove Grace Hopper",
	},
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByTitle(args.label).querySelector("strong")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: args.removeLabel }));
		await expect(args.onRemove).toHaveBeenCalledOnce();
	},
});
