import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { ShellWithPages } from "./shell-with-pages";

const meta = preview.meta({
	component: ShellWithPages,
	parameters: { layout: "fullscreen", router: { initialUrl: "/about" } },
	args: { reader: "member" },
	tags: ["page"],
});

export const SignedIn = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("About Hephaestus");
		await expect(canvas.getByRole("link", { name: /^Version 0\.74\.0/u })).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/Hephaestus/releases/tag/v0.74.0",
		);
		await expect(
			within(canvas.getByRole("navigation", { name: "More about this server" }))
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toEqual(["Privacy", "Imprint", "Accessibility"]);
	},
});

export const SignedInDark = meta.story({ globals: { theme: "dark" } });

export const SignedInPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

export const SignedOut = meta.story({
	args: { reader: "signed-out" },
});

export const SignedOutPhone = meta.story({
	args: { reader: "signed-out" },
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

/** A build without a release number and without a commit. */
export const DevelopmentBuild = meta.story({ args: { environment: "Development" } });

export const ContributorsLoading = meta.story({
	args: { contributors: { contributors: [], contributorsState: { status: "loading" } } },
});

export const ContributorsFailed = meta.story({
	args: {
		contributors: {
			contributors: [],
			contributorsState: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load the contributor list",
		);
	},
});
