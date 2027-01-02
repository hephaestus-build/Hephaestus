import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";

import { exampleResources } from "@/modules/learning/entry/learning-examples";
import { storyEntryLink, LearningTabs } from "@/modules/learning/entry/learning-story";
import { LearningResourcesPage, type LearningResourcesPageProps } from "./LearningResourcesPage";

const meta = preview.meta({
	component: LearningResourcesPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	decorators: [
		(Story) => (
			<LearningTabs open="Resources">
				<Story />
			</LearningTabs>
		),
		withStandardPage,
	],
	tags: ["page"],
	args: {
		state: { status: "ready", resources: exampleResources },
		onTypeChange: fn(),
		search: "",
		onSearchChange: fn(),
		onClear: fn(),
		entryLink: storyEntryLink,
	},
	argTypes: { state: { control: false } },
	render: ({ type, search, onTypeChange, onSearchChange, onClear, ...args }) => (
		<StatefulPatch<Pick<LearningResourcesPageProps, "type" | "search">> initial={{ type, search }}>
			{(value, patch) => (
				<LearningResourcesPage
					{...args}
					{...value}
					onTypeChange={(next) => {
						onTypeChange(next);
						patch({ type: next });
					}}
					onSearchChange={(next) => {
						onSearchChange(next);
						patch({ search: next });
					}}
					onClear={() => {
						onClear();
						patch({ type: undefined, search: "" });
					}}
				/>
			)}
		</StatefulPatch>
	),
});

/** Each row says what it is. A guide on another site says that too. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /^What is mutation testing\?.*Guide · On the web$/u }),
		).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /^Include tests with the change.*Practice$/u }),
		).toBeVisible();
	},
});

export const OneType = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Examples" }));
		await expect(args.onTypeChange).toHaveBeenCalledWith("EXAMPLE");
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
	},
});

/** Clear takes the search and the type away together. */
export const NothingFound = meta.story({
	args: { type: "CASE", search: "mutation" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all resources" }));
		await expect(canvas.getAllByRole("listitem")).toHaveLength(exampleResources.length);
		await expect(canvas.getByRole("radio", { name: "All" })).toBeChecked();
	},
});

/** With one type in the workspace, there is nothing to choose. */
export const OnlyPractices = meta.story({
	args: {
		state: {
			status: "ready",
			resources: exampleResources.filter(({ type }) => type === "PRACTICE"),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("radio")).toBeNull();
	},
});

export const Empty = meta.story({ args: { state: { status: "ready", resources: [] } } });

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
