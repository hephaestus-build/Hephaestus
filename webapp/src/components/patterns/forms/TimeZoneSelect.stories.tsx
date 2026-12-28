import { useState } from "react";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { Field, FieldLabel } from "@/components/ui/field";

import { TimeZoneSelect, type TimeZoneSelectProps } from "./TimeZoneSelect";

const zones = ["UTC", "America/New_York", "Europe/Berlin"];

function TimeZoneField({ value: initial, onChange, ...props }: TimeZoneSelectProps) {
	// Not `useArgs`: Storybook renders again when the args change, and reports the story finished during its play.
	const [value, setValue] = useState(initial);
	return (
		<Field>
			<FieldLabel htmlFor={props.id}>Time zone</FieldLabel>
			<TimeZoneSelect
				{...props}
				value={value}
				onChange={(next) => {
					onChange(next);
					setValue(next);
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
	render: (args) => <TimeZoneField key={args.value} {...args} />,
});

/** A search finds a zone by its distance from UTC. The settings route test searches by name. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Time zone" }));
		await userEvent.type(screen.getByLabelText("Search time zones"), "gmt-");
		await userEvent.click(
			await screen.findByRole("option", { name: /^America\/New York \(GMT-[45]\)$/u }),
		);
		await waitFor(async () => {
			await expect(args.onChange).toHaveBeenCalledWith("America/New_York");
		});
		await expect(canvas.getByRole("combobox", { name: "Time zone" })).toHaveTextContent(
			"America/New York",
		);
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
