import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "~/components/common/Button";

const meta = preview.meta({
	component: Button,
	tags: ["autodocs"],
	args: { children: "Save settings", onClick: fn() },
});

/** The primary action keeps a solid surface on hover and a separate keyboard focus ring. */
export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const save = canvas.getByRole("button", { name: "Save settings" });
		if (Reflect.has(globalThis, "__vitest_browser__")) {
			const browser = await import("vite-plus/test/browser/context");
			await browser.userEvent.hover(save);
			const sample = document.createElement("span");
			sample.style.backgroundColor = "var(--primary-hover)";
			save.after(sample);
			const expected = getComputedStyle(sample).backgroundColor;
			sample.remove();
			await expect(getComputedStyle(save).backgroundColor).toBe(expected);
		}
		await userEvent.tab();
		await expect(save).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onClick).toHaveBeenCalledOnce();
	},
});

export const DarkMode = meta.story({ ...Default.input, globals: { theme: "dark" } });
