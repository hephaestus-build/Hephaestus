import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { LearningPlace } from "@/api/types.gen";

import { Stateful } from "@/stories/stateful";

import type { EditableText } from "@/modules/learning/entry/entry-text";
import { firstText } from "@/modules/learning/entry/what-helps";
import { type PlaceAddresses, ResourceFields, type ResourceFieldsProps } from "./ResourceFields";

const BASE = "https://hephaestus.example/w/acme/work?item=";

/** Addresses as the routes of the app give them. */
const places: PlaceAddresses = {
	placeOf: (address) =>
		address.startsWith(BASE) && address.length > BASE.length
			? { itemId: address.slice(BASE.length), partType: null, partKey: null }
			: null,
	addressOf: ({ itemId }: LearningPlace) => `${BASE}${itemId}`,
	placeLink: ({ itemId }: LearningPlace) => <a href={`?item=${itemId}`} />,
};

const guide: EditableText = {
	...firstText("GUIDE", "How to stack changes"),
	summary: "Three small changes that build on each other.",
	page: "Start with the change that needs nothing else.",
};

const meta = preview.meta({
	component: ResourceFields,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="flex flex-col gap-6">
				<Story />
			</div>
		),
	],
	render: (args: ResourceFieldsProps) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<ResourceFields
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
	args: { id: "resource", value: guide, onChange: fn(), errors: {}, places },
});

/**
 * The text holds the words of one source. Another source empties the page, and the way back brings
 * it again, so a look at the choices loses nothing.
 */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("radio", { name: "A page written here" })).toBeChecked();
		await userEvent.click(canvas.getByRole("radio", { name: "On the web" }));
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Web address" }),
			"https://example.com/stacking",
		);
		await expect(args.onChange).toHaveBeenLastCalledWith({
			...guide,
			source: "WEB",
			page: null,
			webAddress: "https://example.com/stacking",
		});
		await userEvent.click(canvas.getByRole("radio", { name: "A page written here" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(guide);
		await userEvent.click(canvas.getByRole("radio", { name: "On the web" }));
		await expect(canvas.getByRole("textbox", { name: "Web address" })).toHaveValue(
			"https://example.com/stacking",
		);
	},
});

/** The admin pastes the address of the work. Any other address names no place. */
export const InOurWork = meta.story({
	args: { value: { ...guide, source: "ITEM", page: null } },
	play: async ({ args, canvas, userEvent }) => {
		const address = canvas.getByRole("textbox", { name: "Address of the work in Hephaestus" });
		await userEvent.type(address, "https://example.com/1");
		await expect(args.onChange).toHaveBeenLastCalledWith(expect.objectContaining({ place: null }));
		await expect(canvas.queryByRole("link", { name: "Open this work" })).toBeNull();

		await userEvent.clear(address);
		await userEvent.type(address, `${BASE}412`);
		await expect(args.onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ place: { itemId: "412", partType: null, partKey: null } }),
		);
		await expect(address).toHaveValue(`${BASE}412`);
		await expect(canvas.getByRole("link", { name: "Open this work" })).toHaveAttribute(
			"href",
			"?item=412",
		);
		await expect(
			canvas.getByText(/^Everybody in the workspace reads the name and the summary/u),
		).toBeVisible();
	},
});

/** The catalog of the instance has no work to point at, so that choice is not there. */
export const WithoutWork = meta.story({
	args: { places: undefined },
	play: async ({ canvas }) => {
		const choices = canvas.getAllByRole("radio").map((choice) => choice.getAttribute("id"));
		await expect(choices).toStrictEqual([
			expect.stringMatching(/-PAGE$/u),
			expect.stringMatching(/-WEB$/u),
		]);
	},
});

/** A stored place shows as its address. */
export const StoredPlace = meta.story({
	args: {
		value: {
			...guide,
			source: "ITEM",
			page: null,
			place: { itemId: "412", partType: null, partKey: null },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("textbox", { name: "Address of the work in Hephaestus" }),
		).toHaveValue(`${BASE}412`);
	},
});

/** This admin cannot open the work. The place stays until they enter another address, and an empty field brings it back. */
export const ClosedPlace = meta.story({
	args: {
		value: { ...guide, source: "ITEM", page: null, placeHidden: true },
		placeCanStay: true,
	},
	play: async ({ args, canvas, userEvent }) => {
		const closed = /^This is in work that you can’t open/u;
		const address = canvas.getByRole("textbox", { name: "Address of the work in Hephaestus" });
		await expect(address).toHaveValue("");
		await expect(address).toHaveAccessibleDescription(closed);

		await userEvent.type(address, `${BASE}412`);
		await expect(args.onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({
				place: { itemId: "412", partType: null, partKey: null },
				placeHidden: false,
			}),
		);
		await expect(canvas.queryByText(closed)).toBeNull();

		await userEvent.clear(address);
		await expect(args.onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ place: null, placeHidden: true }),
		);
		await expect(canvas.getByText(closed)).toBeVisible();
	},
});

export const WithAProblem = meta.story({
	args: {
		value: { ...guide, source: "WEB", page: null, webAddress: "http://example.com" },
		errors: { webAddress: "Enter a whole address that starts with https://." },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Web address" })).toHaveAccessibleDescription(
			expect.stringContaining("starts with https://"),
		);
	},
});
