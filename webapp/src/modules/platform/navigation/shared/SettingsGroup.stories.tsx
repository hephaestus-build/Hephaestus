import { type ComponentProps, useState } from "react";

import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";

import { SettingsGroup, SettingsRow, SettingSwitch } from "./SettingsGroup";

const onChange = fn();

const meta = preview.meta({
	component: SettingSwitch,
	parameters: { layout: "padded" },
	args: {
		label: "Weekly email",
		description: "A short list of what is open, every Monday.",
		checked: true,
		onChange,
	},
});

function SavedSwitch(props: ComponentProps<typeof SettingSwitch>) {
	const [checked, setChecked] = useState(props.checked);
	return (
		<SettingSwitch
			{...props}
			checked={checked}
			onChange={(next) => {
				props.onChange(next);
				setChecked(next);
			}}
		/>
	);
}

/** A heading, then its rows with a line between them. The switch moves when the saved value does. */
export const Default = meta.story({
	render: (args) => (
		<SettingsGroup title="Email">
			<SavedSwitch {...args} />
			<SettingsRow label="Address" description="Your sign-in account owns the address.">
				<Button variant="outline" size="sm">
					Change
				</Button>
			</SettingsRow>
		</SettingsGroup>
	),
	play: async ({ canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Weekly email" });
		await userEvent.click(control);
		await expect(onChange).toHaveBeenCalledWith(false);
		await expect(control).not.toBeChecked();
	},
});

/** Until the saved value is known, the switch cannot be used. */
export const Loading = meta.story({
	args: { checked: false, loading: true },
	play: async ({ canvas }) => {
		const control = canvas.getByRole("switch", { name: "Weekly email" });
		await expect(control).toBeDisabled();
		await expect(control).toHaveAttribute("aria-busy", "true");
	},
});
