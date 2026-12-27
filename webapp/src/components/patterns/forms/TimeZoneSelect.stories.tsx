import { useArgs } from "storybook/preview-api";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { Field, FieldLabel } from "@/components/ui/field";

import { TimeZoneSelect, type TimeZoneSelectProps } from "./TimeZoneSelect";

const zones = ["UTC", "America/New_York", "Europe/Berlin"];

function TimeZoneField(args: TimeZoneSelectProps, { id }: { id: string }) {
	const [, updateArgs] = useArgs<TimeZoneSelectProps>();
	return (
		<Field>
			<FieldLabel htmlFor={id}>Time zone</FieldLabel>
			<TimeZoneSelect
				{...args}
				id={id}
				onChange={(value) => {
					args.onChange(value);
					updateArgs({ value });
				}}
			/>
		</Field>
	);
}

const meta = preview.meta({
	component: TimeZoneSelect,
	args: {
		id: "zone",
		value: "Europe/Berlin",
		zones,
		onChange: fn(),
	},
	parameters: { controls: { include: ["value", "disabled"] } },
	argTypes: {
		value: { control: "select", options: ["", ...zones] },
		disabled: { control: "boolean" },
	},
	render: TimeZoneField,
});

/** A search finds a zone by its words. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Time zone" }));
		await userEvent.type(screen.getByLabelText("Search time zones"), "new york");
		await userEvent.click(await screen.findByRole("option", { name: "America/New York" }));
		await waitFor(async () => {
			await expect(args.onChange).toHaveBeenCalledWith("America/New_York");
		});
		await expect(screen.queryByRole("listbox", { name: "Time zones" })).not.toBeInTheDocument();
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
