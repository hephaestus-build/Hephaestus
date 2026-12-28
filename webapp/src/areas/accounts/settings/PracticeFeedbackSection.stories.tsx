import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";

import { PracticeFeedbackSection } from "./PracticeFeedbackSection";

const meta = preview.meta({
	component: PracticeFeedbackSection,
	render: (args) => (
		<Stateful initial={args.practiceFeedbackDeliveryEnabled}>
			{(checked, setChecked) => (
				<PracticeFeedbackSection
					{...args}
					practiceFeedbackDeliveryEnabled={checked}
					onTogglePracticeFeedback={(next) => {
						args.onTogglePracticeFeedback(next);
						setChecked(next);
					}}
				/>
			)}
		</Stateful>
	),
	parameters: {
		layout: "centered",
	},
	args: {
		onTogglePracticeFeedback: fn(),
	},
});

export const Enabled = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Comments on your work" })).toBeChecked();
		await expect(canvas.getByText(/merge requests in all workspaces\./u)).toBeVisible();
		await expect(
			canvas.getByText(/It does not turn off reviews or private feedback/u),
		).toBeVisible();
	},
});

/** Space changes the setting without moving focus. A second press restores it. */
export const Disabled = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const toggle = canvas.getByRole("switch", { name: "Comments on your work" });
		toggle.focus();
		await userEvent.keyboard(" ");
		await expect(toggle).toBeChecked();
		await expect(args.onTogglePracticeFeedback).toHaveBeenCalledWith(true);
		await userEvent.keyboard(" ");
		await expect(toggle).not.toBeChecked();
		await expect(args.onTogglePracticeFeedback).toHaveBeenLastCalledWith(false);
		await expect(toggle).toHaveFocus();
	},
	args: {
		practiceFeedbackDeliveryEnabled: false,
	},
});

export const Loading = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: true,
		loading: true,
	},
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("switch", { name: "Comments on your work" });
		await expect(toggle).toHaveAttribute("aria-disabled", "true");
		await expect(toggle).toHaveAttribute("aria-busy", "true");
	},
});

export const Pending = meta.story({
	args: {
		practiceFeedbackDeliveryEnabled: true,
		onTogglePracticeFeedback: fn(),
		pending: true,
	},
	play: async ({ args, canvas, userEvent }) => {
		const toggle = canvas.getByRole("switch", { name: "Comments on your work" });
		await expect(toggle).toHaveAttribute("aria-busy", "true");
		await expect(toggle).not.toHaveAttribute("aria-disabled", "true");
		toggle.focus();
		await expect(toggle).toHaveFocus();
		await userEvent.keyboard(" ");
		await userEvent.click(toggle);
		await expect(toggle).toBeChecked();
		await expect(toggle).toHaveFocus();
		await expect(args.onTogglePracticeFeedback).not.toHaveBeenCalled();
	},
});
