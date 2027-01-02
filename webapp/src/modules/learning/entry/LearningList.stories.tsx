import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { EntryRows } from "./EntryRows";
import { exampleActivities } from "./learning-examples";
import { storyEntryLink, LearningTabs } from "./learning-story";
import { LearningList } from "./LearningList";

/** The frame of each list of Learning. Each list adds its own rows, and a filter if it needs one. */
const meta = preview.meta({
	component: LearningList,
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<LearningTabs open="Activities">
				<Story />
			</LearningTabs>
		),
		withStandardPage,
	],
	args: {
		description: "Small things to try in the work that you do anyway.",
		what: "activities",
		state: { status: "ready" },
		empty: false,
		noMatch: false,
		search: "",
		onSearchChange: fn(),
		onClear: fn(),
		children: (
			<EntryRows
				label="Activities"
				entries={exampleActivities.map(({ key, name, summary, minutes }) => ({
					key,
					name,
					kind: "ACTIVITY",
					type: "ACTIVITY",
					state: "ACTIVE",
					summary,
					minutes,
					source: null,
				}))}
				entryLink={storyEntryLink}
			/>
		),
	},
	argTypes: { children: { control: false }, state: { control: false } },
});

export const Default = meta.story();

export const NothingFound = meta.story({ args: { noMatch: true, search: "woodwork" } });

export const Empty = meta.story({ args: { empty: true } });

export const Loading = meta.story({ args: { state: { status: "loading" } } });

/** Retry names what it loads, because a page can have more than one read. */
export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /\(activities\)$/u })).toBeVisible();
	},
});
