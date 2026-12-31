import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

import { SettingField, SettingSwitch } from "./SettingField";

const meta = preview.meta({
	component: SettingField,
	subcomponents: { SettingSwitch },
	parameters: { layout: "padded" },
	args: {
		label: "Reply address",
		description: "People see it when they answer an email.",
		children: (
			<>
				<Input type="email" defaultValue="team@example.org" />
				<Button variant="outline">Save</Button>
			</>
		),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("textbox", { name: "Reply address" }),
		).toHaveAccessibleDescription("People see it when they answer an email.");
	},
});

/** The control stays usable. The reason stands under the setting that failed. */
export const SaveFailed = meta.story({
	args: { description: undefined, error: "We could not save the address. Try again." },
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Reply address" });
		await expect(field).toBeInvalid();
		await expect(field).toHaveAccessibleDescription("We could not save the address. Try again.");
	},
});

/** The saved value of a switch is not known yet. */
export const Loading = meta.story({
	render: () => (
		<SettingSwitch
			label="Weekly email"
			description="A short list of what is open."
			checked={false}
			loading
			onChange={fn()}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Weekly email" })).toBeDisabled();
	},
});
