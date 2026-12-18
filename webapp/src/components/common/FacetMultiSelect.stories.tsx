import { CircleAlertIcon, CircleCheckIcon } from "lucide-react";
import { expect, fn, mocked, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Switch } from "@/components/ui/switch";
import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";

import { FacetMultiSelect, type FacetMultiSelectProps } from "./FacetMultiSelect";

const eventTypes = [
	{ value: "LOGIN_SUCCESS", label: "Sign-in succeeded" },
	{ value: "LOGIN_FAILURE", label: "Sign-in failed" },
	{ value: "ROLE_CHANGED", label: "Role changed" },
	{ value: "FEATURE_FLAG_CHANGED", label: "Feature flag changed" },
];

const workspaces = [
	{ value: 10, label: "Teaching team", description: "teaching" },
	{ value: 11, label: "Research team", description: "research" },
	{ value: 12, label: "Ärztliche Fortbildung", description: "aerzte" },
];

/** The selection follows each change, as on a filter bar, so a play sees the list it produced. */
function ControlledFacet<TValue extends string | number>(props: FacetMultiSelectProps<TValue>) {
	return (
		<Stateful initial={props.selected}>
			{(selected, setSelected) => (
				<FacetMultiSelect
					{...props}
					selected={selected}
					onChange={(values, details) => {
						setSelected(values);
						props.onChange(values, details);
					}}
				/>
			)}
		</Stateful>
	);
}

const meta = preview.meta({
	component: FacetMultiSelect,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		title: "Event",
		options: eventTypes,
		selected: [],
		onChange: fn(),
	},
	decorators: [
		(Story) => (
			<div className="w-72">
				<Story />
			</div>
		),
	],
});

export const Empty = meta.story();

export const TwoSelected = meta.story({
	args: { selected: ["LOGIN_SUCCESS", "ROLE_CHANGED"] },
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		await expect(within(trigger).getByText("Role changed")).toBeVisible();
	},
});

export const ManySelected = meta.story({
	args: { selected: ["LOGIN_SUCCESS", "LOGIN_FAILURE", "ROLE_CHANGED"] },
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		await expect(within(trigger).getByText("3 selected")).toBeVisible();
	},
});

/** An option carries the icon its status badge carries elsewhere. */
export const WithIcons = meta.story({
	args: {
		title: "Outcome",
		options: [
			{
				value: "MET",
				label: "Met",
				icon: CircleCheckIcon,
				iconClassName: "text-success-foreground",
			},
			{
				value: "NOT_MET",
				label: "Not met",
				icon: CircleAlertIcon,
				iconClassName: "text-destructive",
			},
		],
		selected: ["NOT_MET"],
	},
});

export const FieldVariant = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: workspaces,
		selected: [11],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Workspaces" })).toHaveTextContent(
			"Workspaces: Research team",
		);
	},
});

/** Loading: the caller keeps the facet shut until its options arrive. */
export const Disabled = meta.story({
	args: { disabled: true, selected: ["LOGIN_SUCCESS"] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Event" })).toBeDisabled();
	},
});

export const NoOptions = meta.story({
	args: { variant: "field", title: "Workspaces", options: [], emptyLabel: "No workspaces yet" },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await expectSettledVisible(await screen.findByText("No workspaces yet"));
	},
});

/** The options failed to load: the caller says so where the options would be. */
export const OptionsFailedToLoad = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: [],
		emptyLabel: "We could not load workspaces",
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await expectSettledVisible(await screen.findByText("We could not load workspaces"));
	},
});

export const WithFooter = meta.story({
	args: {
		title: "Practice",
		options: eventTypes,
		footer: <Switch aria-label="Show turned-off practices" />,
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Practice" }));
		await expectSettledVisible(
			await screen.findByRole("switch", { name: "Show turned-off practices" }),
		);
	},
});

export const AccentInsensitiveSearch = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: workspaces,
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await userEvent.type(await screen.findByPlaceholderText("Search…"), "arztliche");
		const options = within(await screen.findByRole("listbox", { name: "Workspaces options" }));
		await expectSettledVisible(await options.findByRole("option", { name: /Ärztliche/u }));
		await expect(options.queryByRole("option", { name: /Teaching/u })).toBeNull();
	},
});

/** The description is search text too: two workspaces can share a display name. */
export const SearchesTheDescription = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: workspaces,
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await userEvent.type(await screen.findByRole("combobox", { name: /^Search/u }), "research");
		const options = within(await screen.findByRole("listbox", { name: "Workspaces options" }));
		await expectSettledVisible(await options.findByRole("option", { name: /Research team/u }));
		await expect(options.getAllByRole("option")).toHaveLength(1);
	},
});

export const SelectsAnOption = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Event" }));
		await userEvent.click(await screen.findByRole("option", { name: "Sign-in succeeded" }));
		await expect(mocked(args.onChange).mock.lastCall?.[0]).toStrictEqual(["LOGIN_SUCCESS"]);
		await expect(mocked(args.onChange).mock.lastCall?.[1].reason).toBe("item-press");
	},
});

/** A numeric value, such as a workspace id, comes back as the number it went in as. */
export const NumericValues = meta.story({
	args: { variant: "field", title: "Workspaces", options: workspaces },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspaces" }));
		await userEvent.click(await screen.findByRole("option", { name: /Teaching team/u }));
		await expect(mocked(args.onChange).mock.lastCall?.[0]).toStrictEqual([10]);
	},
});

/** Choosing toggles an option and keeps the list open for the next one. */
export const ChoosesSeveral = meta.story({
	render: (args) => <ControlledFacet {...args} />,
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Event" }));
		const listbox = await screen.findByRole("listbox", { name: "Event options" });
		await userEvent.click(within(listbox).getByRole("option", { name: "Sign-in failed" }));
		await userEvent.click(within(listbox).getByRole("option", { name: "Role changed" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(
			["LOGIN_FAILURE", "ROLE_CHANGED"],
			expect.objectContaining({ reason: "item-press" }),
		);
		await expect(
			within(listbox).getByRole("option", { name: "Role changed", selected: true }),
		).toBeVisible();
		await userEvent.click(within(listbox).getByRole("option", { name: "Sign-in failed" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(
			["ROLE_CHANGED"],
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/**
 * Clear sits beside the facet, so Tab reaches it: Tab inside the list closes the list. It is a change
 * of its own, and focus goes back to the facet.
 */
export const ClearsTheSelection = meta.story({
	args: { selected: ["LOGIN_SUCCESS"] },
	render: (args) => <ControlledFacet {...args} />,
	play: async ({ args, canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		const clear = canvas.getByRole("button", { name: "Clear event" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.tab();
		await expect(clear).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onChange).toHaveBeenLastCalledWith(
			[],
			expect.objectContaining({ reason: "clear-press" }),
		);
		await expect(screen.queryByRole("listbox")).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Clear event" })).toBeNull();
		await expect(trigger).toHaveFocus();
	},
});

/** Escape closes the list, and focus goes back to the facet that opened it. */
export const EscapeReturnsFocus = meta.story({
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("combobox", { name: "Event" });
		await userEvent.click(trigger);
		const search = await screen.findByRole("combobox", { name: "Search event options" });
		await waitFor(async () => expect(search).toHaveFocus());
		await userEvent.type(search, "role");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("listbox")).toBeNull());
		await expect(trigger).toHaveFocus();
		await userEvent.click(trigger);
		await expect(await screen.findByRole("combobox", { name: "Search event options" })).toHaveValue(
			"",
		);
	},
});
