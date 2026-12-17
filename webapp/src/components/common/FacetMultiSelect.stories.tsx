import { expect, fn, screen, userEvent, within, mocked } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";

import { FacetMultiSelect } from "./FacetMultiSelect";

const eventTypes = [
	{ value: "LOGIN_SUCCESS", label: "Sign-in succeeded" },
	{ value: "LOGIN_FAILURE", label: "Sign-in failed" },
	{ value: "ROLE_CHANGED", label: "Role changed" },
	{ value: "FEATURE_FLAG_CHANGED", label: "Feature flag changed" },
];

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
});

export const ManySelected = meta.story({
	args: { selected: ["LOGIN_SUCCESS", "LOGIN_FAILURE", "ROLE_CHANGED"] },
});

export const FieldVariant = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: [
			{ value: "10", label: "Teaching team", description: "teaching" },
			{ value: "11", label: "Research team", description: "research" },
			{ value: "12", label: "Ärztliche Fortbildung", description: "aerzte" },
		],
	},
});

export const NoOptions = meta.story({
	args: { variant: "field", title: "Workspaces", options: [], emptyLabel: "No workspaces yet" },
});

export const AccentInsensitiveSearch = meta.story({
	args: {
		variant: "field",
		title: "Workspaces",
		options: [
			{ value: "10", label: "Teaching team", description: "teaching" },
			{ value: "12", label: "Ärztliche Fortbildung", description: "aerzte" },
		],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Workspaces" }));
		await userEvent.type(await screen.findByPlaceholderText("Search…"), "arztliche");
		const options = within(await screen.findByRole("listbox", { name: "Workspaces options" }));
		await expectSettledVisible(await options.findByRole("option", { name: /Ärztliche/u }));
		await expect(options.queryByRole("option", { name: /Teaching/u })).toBeNull();
	},
});

export const SelectsAnOption = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Event" }));
		await userEvent.click(await screen.findByRole("option", { name: "Sign-in succeeded" }));
		await expect(mocked(args.onChange).mock.lastCall?.[0]).toStrictEqual(["LOGIN_SUCCESS"]);
	},
});

export const ClearsTheSelection = meta.story({
	args: { selected: ["LOGIN_SUCCESS"] },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Event Sign-in succeeded" }));
		await userEvent.click(await screen.findByRole("button", { name: "Clear selection" }));
		await expect(args.onChange).toHaveBeenCalledWith([]);
	},
});
