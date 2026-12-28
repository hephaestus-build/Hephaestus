import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoOverflowingElement } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { mockPullRequestItemType } from "./fixtures";
import { PracticeAppliesWhenEditor } from "./PracticeAppliesWhenEditor";

const meta = preview.meta({
	component: PracticeAppliesWhenEditor,
	args: {
		id: "applies-when",
		itemType: mockPullRequestItemType,
		value: {
			clauses: [{ changedPath: ["**/*.swift"] }],
			otherwise: "The change has no Swift code.",
		},
		onChange: fn(),
	},
	parameters: { layout: "padded" },
	render: (args) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<PracticeAppliesWhenEditor {...args} value={value} onChange={setValue} />
			)}
		</Stateful>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Condition 1" })).toHaveTextContent(
			"A file changed",
		);
		await expect(canvas.getByRole("textbox", { name: "File paths 1" })).toHaveValue("**/*.swift");
	},
});

export const Empty = meta.story({
	args: { value: { clauses: [], otherwise: "" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add condition" }));
		await userEvent.type(canvas.getByRole("textbox", { name: "File paths 1" }), "src/**");
		await userEvent.click(canvas.getByRole("button", { name: "Remove condition 1" }));
		await expect(canvas.queryByRole("textbox")).toBeNull();
	},
});

export const Loading = meta.story({ args: { disabled: true } });
export const Error = meta.story({
	args: { error: "The conditions could not be saved. Try again." },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(String(args.error));
		await expect(canvas.getByRole("group", { name: "Applies when" })).toHaveAccessibleDescription(
			"A review can start when any condition holds. The conditions could not be saved. Try again.",
		);
	},
});

export const DifferentCondition = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Condition 1" }));
		const options = within(await screen.findByRole("listbox", { name: "Condition 1" }));
		await userEvent.click(options.getByRole("option", { name: "The diff contains text" }));
		await userEvent.type(canvas.getByRole("textbox", { name: "Text to find 1" }), "TODO");
		await expect(canvas.queryByRole("textbox", { name: "File paths 1" })).toBeNull();
		await expectNoOverflowingElement(canvas.getByRole("group", { name: "Applies when" }));
	},
});

export const MergedCondition = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Condition 1" }));
		const options = within(await screen.findByRole("listbox", { name: "Condition 1" }));
		await userEvent.click(options.getByRole("option", { name: "The work has merged" }));
		await expect(canvas.getByRole("combobox", { name: "Condition 1" })).toHaveTextContent(
			"The work has merged",
		);
		await expect(canvas.queryByRole("textbox", { name: "File paths 1" })).toBeNull();
		await expectNoOverflowingElement(canvas.getByRole("group", { name: "Applies when" }));
	},
});

export const SourceChoices = meta.story({
	args: { value: { clauses: [{ hasItems: "" }], otherwise: "There are no comments to check." } },
	play: async ({ canvas, userEvent }) => {
		const source = canvas.getByRole("combobox", { name: "Source 1" });
		await expect(source).toHaveTextContent("Choose a source");
		await userEvent.click(source);
		const options = within(await screen.findByRole("listbox", { name: "Source 1" }));
		await expect(options.getAllByRole("option")).toHaveLength(4);
		await userEvent.click(options.getByRole("option", { name: "General review comments" }));
		await expect(source).toHaveTextContent("General review comments");
		await expect(canvas.queryByRole("textbox", { name: "Source 1" })).toBeNull();
		await expectNoOverflowingElement(canvas.getByRole("group", { name: "Applies when" }));
	},
});

export const NoSources = meta.story({
	args: {
		itemType: { ...mockPullRequestItemType, applicabilitySources: [] },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Condition 1" }));
		const options = within(await screen.findByRole("listbox", { name: "Condition 1" }));
		await expect(options.queryByRole("option", { name: "A source is not empty" })).toBeNull();
		await expect(options.getByRole("option", { name: "A file changed" })).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});
