import { expect, fn, screen, userEvent, mocked, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";

import { SelectFilter } from "./SelectFilter";

/**
 * One labelled select in a filter toolbar. Its first choice filters nothing and reports `undefined`,
 * so no sentinel value ever reaches a URL.
 */
const meta = preview.meta({
	component: SelectFilter,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		label: "Timeframe",
		allLabel: "All time",
		options: [
			{ value: "7d", label: "Last 7 days" },
			{ value: "30d", label: "Last 30 days" },
			{ value: "90d", label: "Last 90 days" },
		],
		value: undefined,
		onChange: fn(),
	},
	render: (args) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<SelectFilter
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

/** Choosing an option reports its value and shows its label. */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		const select = canvas.getByRole("combobox", { name: "Timeframe" });
		await expect(select).toHaveTextContent("All time");

		await userEvent.click(select);
		await userEvent.click(await screen.findByRole("option", { name: "Last 30 days" }));

		await expect(mocked(args.onChange).mock.lastCall?.[0]).toBe("30d");
		await expect(select).toHaveTextContent("Last 30 days");
	},
});

/** Choosing the first option clears the filter: the change reports `undefined`. */
export const WithSelection = meta.story({
	args: { value: "7d" },
	play: async ({ args, canvas }) => {
		const select = canvas.getByRole("combobox", { name: "Timeframe" });
		await expect(select).toHaveTextContent("Last 7 days");

		await userEvent.click(select);
		await userEvent.click(await screen.findByRole("option", { name: "All time" }));

		await expect(mocked(args.onChange).mock.lastCall?.[0]).toBe(undefined);
		await expect(select).toHaveTextContent("All time");
	},
});

/** On a phone, an option wider than the screen keeps its whole name: the list scrolls sideways to it. */
export const LongOptionOnAPhone = meta.story({
	globals: { viewport: { value: "mobile" } },
	args: {
		label: "Group",
		allLabel: "All groups",
		options: [
			{
				value: "long",
				label: "Work that is ready for review and explains itself to its reviewers",
			},
		],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Group" }));
		const option = await screen.findByRole("option", { name: /^Work that is ready/u });
		const list = screen.getByRole("listbox");
		await expect(list.scrollWidth).toBeGreaterThan(list.clientWidth);
		list.scrollLeft = list.scrollWidth;
		const name = within(option).getByText(/^Work that is ready/u);
		await expect(name.scrollWidth).toBe(name.clientWidth);
		await expect(name.getBoundingClientRect().right).toBeLessThanOrEqual(
			list.getBoundingClientRect().right,
		);
	},
});
