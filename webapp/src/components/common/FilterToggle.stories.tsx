import type { Meta, StoryObj } from "@storybook/react-vite";
import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, within } from "storybook/test";

import { Stateful } from "@/stories/stateful";

import { FilterToggle } from "./FilterToggle";

const OPTIONS = [
	{ value: "ALL", label: "All work", shortLabel: "All", srSuffix: "work" },
	{ value: "scm.pull_request", label: "Pull or merge requests" },
	{ value: "scm.issue", label: "Issues" },
	{ value: "docs.document", label: "Documents" },
] as const;

const meta = {
	component: FilterToggle,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { label: "Filter by kind of work", options: OPTIONS, value: "ALL", onChange: fn() },
	render: (args) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<FilterToggle
					{...args}
					value={value}
					onChange={(next) => {
						args.onChange(next);
						setValue(next);
					}}
				/>
			)}
		</Stateful>
	),
} satisfies Meta<typeof FilterToggle>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	play: async ({ args, canvas, userEvent }) => {
		const filter = canvas.getByRole("radiogroup", { name: "Filter by kind of work" });
		await checkPattern(filter, "radio-group");
		await userEvent.click(within(filter).getByRole("radio", { name: "Issues" }));
		await expect(args.onChange).toHaveBeenLastCalledWith("scm.issue");
	},
};

/** The chip is shortened to fit the row; the accessible name still names the filter in full. */
export const ShortenedChipKeepsItsName: Story = {
	play: async ({ canvas }) => {
		const filter = canvas.getByRole("radiogroup", { name: "Filter by kind of work" });
		await expect(within(filter).getByRole("radio", { name: "All work" })).toBeVisible();
	},
};

export const Chosen: Story = {
	args: { value: "docs.document" },
	play: async ({ canvas }) => {
		const filter = canvas.getByRole("radiogroup", { name: "Filter by kind of work" });
		await expect(within(filter).getByRole("radio", { checked: true })).toHaveTextContent(
			"Documents",
		);
	},
};

export const NarrowViewport: Story = {
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		// The segmented control is display-none here, so the select is the whole control.
		await expect(canvas.getByRole("combobox", { name: "Filter by kind of work" })).toBeVisible();
	},
};

export const DarkMode: Story = { globals: { theme: "dark" } };
