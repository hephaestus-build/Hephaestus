import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { NOT_PUBLISHED, PUBLISHED_IMPRINT } from "@/stories/legal-texts";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ImprintPage } from "./ImprintPage";

const meta = preview.meta({
	component: ImprintPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: { reader: "member", state: PUBLISHED_IMPRINT },
	tags: ["page"],
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Publisher" })).toBeVisible();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});

/** What anybody reads where the operator published nothing. */
export const NotPublishedVisitor = meta.story({
	args: { reader: "signed-out", state: NOT_PUBLISHED },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(canvas.getByText("The imprint is unavailable on this server.")).toBeVisible();
	},
});

/** Only an instance admin can do something about it, so only they read where. */
export const NotPublishedAdmin = meta.story({
	args: { reader: "instance-admin", state: NOT_PUBLISHED },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Publish the legal pages/u })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { reader: "signed-out", state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Loading the imprint" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const LoadFailed = meta.story({
	args: { reader: "signed-out", state: { status: "error", onRetry: fn(), pending: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the imprint");
	},
});
