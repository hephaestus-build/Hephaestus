import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { LearningTabs } from "@/modules/learning/entry/learning-story";
import { managedEntries } from "@/modules/learning/entry/manage-examples";
import { LearningResourcesManagePage } from "./LearningResourcesManagePage";

const meta = preview.meta({
	component: LearningResourcesManagePage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<LearningTabs open="Resources">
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
		onTypeChange: fn(),
		onClear: fn(),
		entryLink: ({ key }) => <a href={`?entry=${key}`} />,
		releasesLink: <a href="?page=releases" />,
		catalogLink: <a href="?page=catalog" />,
		onCreate: fn(async () => true),
		onSetHelpsWith: fn(async () => true),
		onSetState: fn(),
		onDelete: fn(),
	},
});

/** Every practice, guide, example and case, each once, with all that it helps with. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const list = within(canvas.getByRole("list", { name: "Resources" }));
		await expect(list.getAllByRole("listitem")).toHaveLength(10);
		await expect(
			list.getByText(
				"Practice that helps with Limiting work to one thing and Writing maintainable code.",
			),
		).toBeVisible();
		await expect(list.getByText("Practice that helps with nothing yet.")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** One type at a time. Only the types that the workspace has can be chosen. */
export const OneType = meta.story({
	render: (args) => (
		<Stateful initial={args.type}>
			{(type, setType) => (
				<LearningResourcesManagePage {...args} type={type} onTypeChange={setType} />
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Examples" }));
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: "A migration in three changes" })).toBeVisible();
	},
});

/** A search and a type that leave nothing. One button removes both. */
export const NothingFound = meta.story({
	args: { search: "deploy", type: "CASE" },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all resources" }));
		await expect(args.onClear).toHaveBeenCalledOnce();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", entries: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No resources here yet" })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading resources" })).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the resources");
	},
});
