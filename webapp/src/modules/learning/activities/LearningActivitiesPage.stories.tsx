import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { exampleActivities } from "@/modules/learning/entry/learning-examples";
import { storyEntryLink, LearningTabs } from "@/modules/learning/entry/learning-story";
import { LearningActivitiesPage } from "./LearningActivitiesPage";

const meta = preview.meta({
	component: LearningActivitiesPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	decorators: [
		(Story) => (
			<LearningTabs open="Activities">
				<Story />
			</LearningTabs>
		),
		withStandardPage,
	],
	tags: ["page"],
	args: {
		state: { status: "ready", activities: exampleActivities },
		search: "",
		onSearchChange: fn(),
		entryLink: storyEntryLink,
	},
	argTypes: { state: { control: false } },
	render: ({ search, onSearchChange, ...args }) => (
		<Stateful initial={search}>
			{(value, setValue) => (
				<LearningActivitiesPage
					{...args}
					search={value}
					onSearchChange={(next) => {
						onSearchChange(next);
						setValue(next);
					}}
				/>
			)}
		</Stateful>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /^Break your code and watch the test.*10 min$/u }),
		).toHaveAttribute("href", "#break-your-code-and-watch-the-test");
	},
});

/** The search also finds an activity by the outcome that it helps with. */
export const SearchByOutcome = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(
			canvas.getByRole("searchbox", { name: "Search activities" }),
			"fails sometimes",
		);
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: /^Corner a test/u })).toBeVisible();
	},
});

export const NothingFound = meta.story({
	args: { search: "woodwork" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all activities" }));
		await expect(canvas.getAllByRole("listitem")).toHaveLength(6);
	},
});

/** An activity can leave out how long it takes. */
export const WithoutMinutes = meta.story({
	args: {
		state: {
			status: "ready",
			activities: exampleActivities.map((activity) => ({ ...activity, minutes: null })),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/ min$/u)).toBeNull();
	},
});

export const Empty = meta.story({ args: { state: { status: "ready", activities: [] } } });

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
