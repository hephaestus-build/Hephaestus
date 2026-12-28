import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { ShellWithPages } from "./shell-with-pages";

const meta = preview.meta({
	component: ShellWithPages,
	parameters: { layout: "fullscreen", router: { initialUrl: "/accessibility" } },
	args: { reader: "member" },
	tags: ["page"],
});

export const SignedIn = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Accessibility");
		await expect(canvas.getByRole("button", { name: "Report a barrier" })).toBeVisible();
	},
});

export const SignedInDark = meta.story({ globals: { theme: "dark" } });

export const SignedInPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

export const SignedOut = meta.story({
	args: { reader: "signed-out" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /^report a barrier on GitHub/u }),
		).toHaveAttribute("target", "_blank");
	},
});

export const SignedOutPhone = meta.story({
	args: { reader: "signed-out" },
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});
