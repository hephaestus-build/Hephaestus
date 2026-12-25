import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { Field, FieldLabel } from "@/components/ui/field";

import { TimeZoneCombobox } from "./TimeZoneCombobox";

const meta = preview.meta({
	component: TimeZoneCombobox,
	tags: ["autodocs"],
	args: {
		id: "zone",
		value: "Europe/Berlin",
		zones: ["UTC", "America/New_York", "Europe/Berlin"],
		onChange: fn(),
	},
	decorators: [
		(Story) => (
			<Field>
				<FieldLabel htmlFor="zone">Time zone</FieldLabel>
				<Story />
			</Field>
		),
	],
});

/** A search finds a zone by its words. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Time zone" }));
		await userEvent.type(screen.getByLabelText("Search time zones"), "new york");
		await userEvent.click(await screen.findByRole("option", { name: "America/New_York" }));
		await expect(args.onChange).toHaveBeenCalledWith("America/New_York");
	},
});

/** Nobody chose a zone yet. */
export const NoZone = meta.story({
	args: { value: "" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Time zone" })).toHaveTextContent(
			"Choose a time zone",
		);
	},
});
