import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { themeColor } from "@/stories/theme-color";

import { ActionButton } from "./ActionButton";

const meta = preview.meta({
	component: ActionButton,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { children: "See this group across the workspace", onClick: fn() },
});

export const AtRest = meta.story({
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: "See this group across the workspace" });
		await expect(button).not.toHaveAttribute("data-pressed");
		await expect(button).not.toHaveAttribute("aria-pressed");
		await expect(getComputedStyle(button).backgroundColor).toBe(
			themeColor(button, "button-outline"),
		);
	},
});

export const AtRestDark = meta.story({ ...AtRest.input, globals: { theme: "dark" } });

export const Pressed = meta.story({
	play: async ({ args, canvas }) => {
		const button = canvas.getByRole("button", { name: "See this group across the workspace" });
		const primary = themeColor(button, "primary");
		const user = userEvent.setup();
		await user.pointer({ keys: "[MouseLeft>]", target: button });
		await expect(button).toHaveAttribute("data-pressed");
		await waitFor(async () => expect(getComputedStyle(button).backgroundColor).toBe(primary));
		await user.pointer({ keys: "[/MouseLeft]", target: button });
		await expect(button).not.toHaveAttribute("data-pressed");
		button.focus();
		await user.keyboard("{Enter>}");
		await expect(button).toHaveAttribute("data-pressed");
		await waitFor(async () => expect(getComputedStyle(button).backgroundColor).toBe(primary));
		await user.keyboard("{/Enter}");
		await expect(button).not.toHaveAttribute("data-pressed");
		await expect(args.onClick).toHaveBeenCalledTimes(2);
		button.blur();
		await waitFor(async () =>
			expect(getComputedStyle(button).backgroundColor).toBe(themeColor(button, "button-outline")),
		);
	},
});

export const PressedDark = meta.story({ ...Pressed.input, globals: { theme: "dark" } });

export const Disabled = meta.story({
	args: { disabled: true },
});
