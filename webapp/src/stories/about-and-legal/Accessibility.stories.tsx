import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { PUBLISHED_ACCESSIBILITY } from "./legal-texts";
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

/** A public body publishes its own statement, which takes the place of what the project knows. */
export const Published = meta.story({
	args: { accessibility: PUBLISHED_ACCESSIBILITY },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Accessibility statement" }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Accessibility status" })).toBeNull();
		await expect(canvas.getByText("Last updated: 3 November 2026")).toBeVisible();
	},
});

export const PublishedPhone = meta.story({
	args: { reader: "signed-out", accessibility: PUBLISHED_ACCESSIBILITY },
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

export const Loading = meta.story({
	args: { accessibility: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("group", { name: "Loading the accessibility statement" }),
		).toHaveAttribute("aria-busy", "true");
	},
});
