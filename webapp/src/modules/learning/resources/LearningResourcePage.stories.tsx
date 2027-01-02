import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { exampleEntry } from "@/modules/learning/entry/learning-examples";
import { storyBack, storyEntryLink } from "@/modules/learning/entry/learning-story";
import { LearningResourcePage } from "./LearningResourcePage";

const meta = preview.meta({
	component: LearningResourcePage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		back: storyBack,
		state: { status: "ready", entry: exampleEntry("ships-tests-with-the-change") },
		entryLink: storyEntryLink,
		placeLink: ({ itemId }) => <a href={`#item-${itemId}`} />,
	},
	argTypes: { state: { control: false } },
});

/** How the team works, with a picture. */
export const Practice = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: /^Three steps for a bug fix/u })).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 2, name: "How to do it" })).toBeVisible();
	},
});

/** A page with a table and code. */
export const Example = meta.story({
	args: { state: { status: "ready", entry: exampleEntry("one-discount-three-tests") } },
});

/** The words are on another site. The button names the site. */
export const OnTheWeb = meta.story({
	args: { state: { status: "ready", entry: exampleEntry("what-is-mutation-testing") } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "Read it on stryker-mutator.io (opens in a new tab)" }),
		).toHaveAttribute("href", "https://stryker-mutator.io/docs/");
	},
});

/** Only an https address becomes a link. */
export const UnsafeAddress = meta.story({
	args: {
		state: {
			status: "ready",
			entry: {
				...exampleEntry("what-is-mutation-testing"),
				webAddress: "http://example.org/mutation-testing",
				helpsWith: [],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: /Read it/u })).toBeNull();
	},
});

/** The words are in work of this workspace that the reader can open. */
export const InTheWork = meta.story({
	args: { state: { status: "ready", entry: exampleEntry("how-we-tested-the-import") } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "See it in the work" })).toHaveAttribute(
			"href",
			"#item-9f0c5a52-1f0e-4a5b-9a57-2f2b1f4f6a11",
		);
	},
});

/** The reader cannot open the work. The page says so and names no item. */
export const WorkClosed = meta.story({
	args: {
		state: {
			status: "ready",
			entry: { ...exampleEntry("how-we-tested-the-import"), place: null, placeHidden: true },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This is in work that you can’t open.")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "See it in the work" })).toBeNull();
	},
});

/** Somebody deleted the work. */
export const WorkGone = meta.story({
	args: {
		state: {
			status: "ready",
			entry: { ...exampleEntry("how-we-tested-the-import"), place: null },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The work that this was in is gone.")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "See it in the work" })).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
});

export const Phone = meta.story({
	args: { state: { status: "ready", entry: exampleEntry("one-discount-three-tests") } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
