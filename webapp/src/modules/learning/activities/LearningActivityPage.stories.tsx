import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { exampleEntry } from "@/modules/learning/entry/learning-examples";
import { storyBack, storyEntryLink } from "@/modules/learning/entry/learning-story";
import { LearningActivityPage } from "./LearningActivityPage";

const meta = preview.meta({
	component: LearningActivityPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		back: storyBack,
		state: { status: "ready", entry: exampleEntry("break-your-code-and-watch-the-test") },
		entryLink: storyEntryLink,
	},
	argTypes: { state: { control: false } },
});

/** What to do, how the reader notices that it worked, and what helps on the way. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("10 min")).toBeVisible();
		await expect(canvas.getByText("Done when").parentElement).toHaveTextContent(
			/Your test failed while the code was wrong/u,
		);
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toStrictEqual(["What helps", "Helps with"]);
		await expect(
			within(canvas.getByRole("region", { name: "Helps with" })).getByRole("link", {
				name: /^Tell what a passing test run proves/u,
			}),
		).toBeVisible();
	},
});

/** Without minutes, and with nothing that helps: only what to do. */
export const OnlyTheSteps = meta.story({
	args: {
		state: {
			status: "ready",
			entry: {
				...exampleEntry("corner-a-flaky-test"),
				minutes: null,
				helpedBy: [],
				helpsWith: [],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { level: 2 })).toBeNull();
		await expect(canvas.queryByText(/ min$/u)).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
