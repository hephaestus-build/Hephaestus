import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { NOT_PUBLISHED } from "./legal-texts";
import { ShellWithPages } from "./shell-with-pages";

const meta = preview.meta({
	component: ShellWithPages,
	parameters: { layout: "fullscreen", router: { initialUrl: "/imprint" } },
	args: { reader: "member" },
	tags: ["page"],
});

export const SignedIn = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Imprint");
		await expect(canvas.getByRole("heading", { level: 2, name: "Publisher" })).toBeVisible();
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

/** What anybody reads where the operator published nothing. */
export const NotPublishedVisitor = meta.story({
	args: { reader: "signed-out", imprint: NOT_PUBLISHED },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(canvas.getByText(/has not published its imprint yet/u)).toBeVisible();
	},
});

/** Only an instance admin can do something about it, so only they read where. */
export const NotPublishedAdmin = meta.story({
	args: { reader: "instance-admin", imprint: NOT_PUBLISHED },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Publish the legal pages/u })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { reader: "signed-out", imprint: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Loading the imprint" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const LoadFailed = meta.story({
	args: { reader: "signed-out", imprint: { status: "error" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the imprint");
	},
});
