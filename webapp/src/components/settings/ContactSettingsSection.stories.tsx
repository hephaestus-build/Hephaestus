import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn, screen, userEvent } from "storybook/test";

import type { ContactSettings } from "./contact-settings";
import { ContactSettingsSection } from "./ContactSettingsSection";

const onChange = fn();
const onReset = fn();

const DEFAULTS: ContactSettings = {
	initiative: { value: "SOMETIMES", isDefault: true },
	preferredRoute: { value: "APP", isDefault: true },
	paused: { value: false, isDefault: true },
	revision: 3,
};

const CHOSEN: ContactSettings = {
	initiative: { value: "OFTEN", isDefault: false },
	preferredRoute: { value: "SLACK_DM", isDefault: false },
	paused: { value: false, isDefault: true },
	revision: 4,
};

const ready = {
	status: "ready",
	settings: DEFAULTS,
	isSaving: false,
	onChange,
	onReset,
} as const;

const meta = {
	component: ContactSettingsSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { state: ready },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
} satisfies Meta<typeof ContactSettingsSection>;

export default meta;
type Story = StoryObj<typeof meta>;

/** No choice yet: every setting follows the default, so none offers Use default. */
export const AllDefaults: Story = {
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Default")).toHaveLength(3);
		await expect(canvas.queryByRole("button", { name: /use default/iu })).toBeNull();
	},
};

/** A chosen setting offers its reverse, Use default; a default one does not. */
export const SomeChosen: Story = {
	args: { state: { ...ready, settings: CHOSEN } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Default")).toHaveLength(1);
		await userEvent.click(
			canvas.getByRole("button", { name: "Use default for Where Hephaestus reaches you" }),
		);
		await expect(onReset).toHaveBeenCalledWith("preferredRoute");
		await expect(
			canvas.queryByRole("button", { name: "Use default for Pause Hephaestus" }),
		).toBeNull();
	},
};

export const ChangeInitiative: Story = {
	play: async ({ canvas }) => {
		await userEvent.click(
			canvas.getByRole("combobox", { name: "Notifications about what Hephaestus noticed" }),
		);
		await userEvent.click(await screen.findByRole("option", { name: "Only when agreed" }));
		await expect(onChange).toHaveBeenCalledWith("initiative", "ONLY_WHEN_AGREED");
	},
};

export const TurnOnPause: Story = {
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "Pause Hephaestus" }));
		await expect(onChange).toHaveBeenCalledWith("paused", true);
	},
};

/** Every control waits while a change saves. */
export const Saving: Story = {
	args: { state: { ...ready, settings: CHOSEN, isSaving: true } },
	play: async ({ canvas }) => {
		// The switch is not a native control, so it reports the wait with `aria-disabled`.
		await expect(canvas.getByRole("switch", { name: "Pause Hephaestus" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(
			canvas.getByRole("button", { name: "Use default for Where Hephaestus reaches you" }),
		).toBeDisabled();
	},
};

/** The settings changed on another device first: the current ones show, and the person makes the change again. */
export const ChangedElsewhere: Story = {
	args: { state: { ...ready, settings: CHOSEN, saveProblem: { kind: "stale" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your contact settings changed somewhere else")).toBeVisible();
	},
};

export const SaveFailed: Story = {
	args: {
		state: {
			...ready,
			saveProblem: { kind: "failed", error: { status: 500, title: "Internal Server Error" } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your change was not saved")).toBeVisible();
	},
};

/** A value that this release does not know shows as "Another choice", not as its code. */
export const UnknownValue: Story = {
	args: {
		state: {
			...ready,
			settings: { ...DEFAULTS, initiative: { value: "RARELY", isDefault: false } },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("combobox", { name: "Notifications about what Hephaestus noticed" }),
		).toHaveTextContent("Another choice");
	},
};

export const Loading: Story = {
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("switch")).toBeNull();
	},
};

export const LoadError: Story = {
	args: {
		state: { status: "error", error: { status: 503, title: "Service Unavailable" }, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/could not load your contact settings/iu)).toBeVisible();
	},
};
