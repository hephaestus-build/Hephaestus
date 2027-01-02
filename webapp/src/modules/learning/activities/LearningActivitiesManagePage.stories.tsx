import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LearningTabs } from "@/modules/learning/entry/learning-story";
import { managedEntries } from "@/modules/learning/entry/manage-examples";
import { LearningActivitiesManagePage } from "./LearningActivitiesManagePage";

const meta = preview.meta({
	component: LearningActivitiesManagePage,
	tags: ["page"],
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
	},
});

/** Every activity with what it helps with. One is a draft, and the catalog has a new text for another. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("list", { name: "Activities" })).getAllByRole("listitem");
		await expect(rows).toHaveLength(2);
		await expect(rows[0]).toHaveTextContent(
			/Split your next change.*Activity that helps with Split a large change into parts that each work alone\./u,
		);
		await expect(rows[1]).toHaveTextContent(/Review one change together.*Not published/u);
		await expect(
			canvas.getByText("The catalog has a new text for Split your next change"),
		).toBeVisible();
	},
});

/** With one type, the dialog asks only for the name, the key and what the activity helps with. */
export const StartAnActivity = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "New activity" }));
		const dialog = within(await screen.findByRole("dialog", { name: "New activity" }));
		await userEvent.type(dialog.getByRole("textbox", { name: "Name" }), "Pair for one hour");
		await userEvent.click(dialog.getByRole("button", { name: "Create activity" }));
		await expect(args.onCreate).toHaveBeenCalledWith({
			type: "ACTIVITY",
			key: "pair-for-one-hour",
			name: "Pair for one hour",
			helpsWith: [],
		});
	},
});

/** A search also finds an activity by what it helps with. */
export const FoundByWhatItHelpsWith = meta.story({
	args: { search: "reason" },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: "Review one change together" })).toBeVisible();
	},
});

export const NothingFound = meta.story({
	args: { search: "deploy" },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all activities" }));
		await expect(args.onSearchChange).toHaveBeenCalledWith("");
	},
});

/** The workspace has outcomes and resources, and no activity yet. */
export const Empty = meta.story({
	args: {
		state: {
			status: "ready",
			entries: managedEntries.filter(({ kind }) => kind !== "ACTIVITY"),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No activities here yet" })).toBeVisible();
		await expect(canvas.queryByRole("searchbox")).toBeNull();
	},
});

const longName =
	"Explaining the reasons for a decision so that a teammate who joins next quarter can still follow it without asking";

export const LongNames = meta.story({
	args: {
		state: {
			status: "ready",
			entries: managedEntries.map((entry) => ({
				...entry,
				name: `${entry.name}: ${longName}`,
				helpsWith: entry.helpsWith.map((ref) => ({ ...ref, name: `${ref.name}: ${longName}` })),
			})),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading activities" })).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the activities");
	},
});
