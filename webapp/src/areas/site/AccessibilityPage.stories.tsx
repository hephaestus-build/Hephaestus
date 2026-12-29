import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { NOT_PUBLISHED, PUBLISHED_ACCESSIBILITY } from "@/stories/legal-texts";
import { expectNoPageOverflow } from "@/stories/reflow";

import { AccessibilityPage } from "./AccessibilityPage";

const meta = preview.meta({
	component: AccessibilityPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: { reader: "member", state: NOT_PUBLISHED, onReport: fn() },
	tags: ["page"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Report a barrier" })).toBeVisible();
	},
});

export const SignedOut = meta.story({
	args: { reader: "signed-out", onReport: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /^report a barrier on GitHub/u }),
		).toHaveAttribute("target", "_blank");
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

/** A public body publishes its own statement, which takes the place of what the project knows. */
export const Published = meta.story({
	args: { state: PUBLISHED_ACCESSIBILITY },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Accessibility statement" }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Accessibility status" })).toBeNull();
		await expect(canvas.getByText("Last updated: 3 November 2026")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("group", { name: "Loading the accessibility statement" }),
		).toHaveAttribute("aria-busy", "true");
	},
});

/** The page still says what the project knows. */
export const LoadFailed = meta.story({
	args: { state: { status: "error" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Accessibility status" })).toBeVisible();
	},
});
