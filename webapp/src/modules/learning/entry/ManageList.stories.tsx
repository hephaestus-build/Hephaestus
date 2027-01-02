import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { LearningTabs } from "./learning-story";
import { managedEntries } from "./manage-examples";
import { ManageList } from "./ManageList";
import { ManageRows } from "./ManageRows";

const activities = managedEntries.filter(({ kind }) => kind === "ACTIVITY");

const meta = preview.meta({
	component: ManageList,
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
		state: { status: "ready", entries: managedEntries },
		what: "activities",
		newLabel: "New activity",
		types: ["ACTIVITY"],
		description: "What members can try in their own work.",
		emptyDescription: "Take activities from the catalog, or write your own.",
		own: activities,
		noMatch: false,
		onClear: fn(),
		pendingKeys: new Set<string>(),
		creating: false,
		search: "",
		onSearchChange: fn(),
		entryLink: ({ key }) => <a href={`?entry=${key}`} />,
		releasesLink: <a href="?page=releases" />,
		catalogLink: <a href="?page=catalog" />,
		onCreate: fn(async () => true),
		onSetHelpsWith: fn(async () => true),
		onSetState: fn(),
		onDelete: fn(),
		children: (menu) => (
			<ManageRows
				label="Activities"
				entries={activities}
				entryLink={({ key }) => <a href={`?entry=${key}`} />}
				menu={menu}
			/>
		),
	},
});

/** The frame of each Manage list. The list below the search comes from the page. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(activities.length);
	},
});

/** Nobody can start an entry before the list is there: its key could be in use. */
export const Loading = meta.story({
	args: { state: { status: "loading" }, own: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading activities" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "New activity" })).toBeDisabled();
	},
});

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
		own: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the activities");
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});
