import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { themeColor } from "@/stories/theme-color";

import { SettingField, SettingSwitch } from "./SettingField";

const offAboveChange = fn();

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

/**
 * A higher level is off. The switch shows the value of its own level without the active colour, the
 * reason stands beside it and describes it, and a press still changes the value.
 */
export const OffAbove = meta.story({
	render: () => (
		<SettingSwitch
			label="Weekly email"
			description="An instance admin turned email off, so nothing is sent. This switch keeps its value."
			checked
			offAbove="Off for the instance"
			onChange={offAboveChange}
		/>
	),
	play: async ({ canvas }) => {
		const weekly = canvas.getByRole("switch", { name: "Weekly email" });
		await expect(weekly).toBeChecked();
		await expect(canvas.getByText("Off for the instance")).toBeVisible();
		await expect(weekly).toHaveAccessibleDescription(
			"Off for the instance An instance admin turned email off, so nothing is sent. This switch keeps its value.",
		);
		await expect(getComputedStyle(weekly).backgroundColor).toBe(
			themeColor(weekly, "muted-foreground"),
		);
		await userEvent.click(weekly);
		await expect(offAboveChange).toHaveBeenCalledWith(false);
	},
});
