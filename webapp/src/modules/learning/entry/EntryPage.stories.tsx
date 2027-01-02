import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { EntryPageFrame, EntryText } from "./EntryPage";
import { exampleEntry } from "./learning-examples";
import { storyBack } from "./learning-story";

/** The frame of the page of each entry. The page of a kind adds its own parts below the summary. */
const meta = preview.meta({
	component: EntryPageFrame,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		back: storyBack,
		state: { status: "ready", entry: exampleEntry("break-your-code-and-watch-the-test") },
		children: (entry) => <EntryText entry={entry} />,
	},
	argTypes: { children: { control: false }, state: { control: false } },
});

export const Default = meta.story();

/** A type that a newer server added still has a name, a summary and a page. */
export const UnknownType = meta.story({
	args: {
		state: {
			status: "ready",
			entry: Object.assign(exampleEntry("one-discount-three-tests"), { type: "QUIZ" }),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "One discount, three tests" }),
		).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load this page");
	},
});

export const NotFound = meta.story({ args: { state: { status: "ready" } } });
