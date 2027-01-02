import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { changeSourceInput } from "@/stories/change-source-input";
import { Stateful } from "@/stories/stateful";

import { FilterToggle } from "./FilterToggle";

const OPTIONS = [
	{ value: "ALL", label: "All work", shortLabel: "All", srSuffix: "work" },
	{ value: "github.pull_request", label: "Pull or merge requests" },
	{ value: "github.issue", label: "Issues" },
	{ value: "outline.document", label: "Documents" },
] as const;

const meta = preview.meta({
	component: FilterToggle,
	parameters: { layout: "padded" },
	args: { label: "Filter by kind of work", options: OPTIONS, value: "ALL", onChange: fn() },
	render: (args) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<FilterToggle
					{...args}
					value={value}
					onChange={(next, details) => {
						args.onChange(next, details);
						setValue(next);
					}}
				/>
			)}
		</Stateful>
	),
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const filter = canvas.getByRole("radiogroup", { name: "Filter by kind of work" });
		await checkPattern(filter, "radio-group");
		const { user, pointerSource } = changeSourceInput(userEvent);
		await user.click(within(filter).getByRole("radio", { name: "Issues" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(
			"github.issue",
			expect.objectContaining({ source: pointerSource }),
		);
	},
});

/** A change from the keyboard says so: the caller gets UI SDK's change details, not only the value. */
export const KeyboardChangeSaysSo = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const filter = canvas.getByRole("radiogroup", { name: "Filter by kind of work" });
		const { user, keyboardSource } = changeSourceInput(userEvent);
		within(filter).getByRole("radio", { name: "All work" }).focus();
		await user.keyboard("{ArrowRight}");
		await expect(args.onChange).toHaveBeenLastCalledWith(
			"github.pull_request",
			expect.objectContaining({ source: keyboardSource }),
		);
	},
});

/** The chip is shortened to fit the row; the accessible name still names the filter in full. */
export const ShortenedChipKeepsItsName = meta.story({
	play: async ({ canvas }) => {
		const filter = canvas.getByRole("radiogroup", { name: "Filter by kind of work" });
		await expect(within(filter).getByRole("radio", { name: "All work" })).toBeVisible();
	},
});

export const Chosen = meta.story({
	args: { value: "outline.document" },
	play: async ({ canvas }) => {
		const filter = canvas.getByRole("radiogroup", { name: "Filter by kind of work" });
		await expect(within(filter).getByRole("radio", { checked: true })).toHaveTextContent(
			"Documents",
		);
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		// The segmented control is display-none here, so the select is the whole control.
		await expect(canvas.getByRole("combobox", { name: "Filter by kind of work" })).toBeVisible();
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });

export const FormattedChoice = meta.story({
	args: {
		options: [
			{ value: "outline.document", label: "Documents", content: <strong>Documents</strong> },
		],
		value: "outline.document",
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("radio", { name: "Documents" }).querySelector("strong"),
		).toBeVisible();
	},
});
