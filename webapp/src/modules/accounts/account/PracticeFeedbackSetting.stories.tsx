import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";

import { PracticeFeedbackSetting } from "./PracticeFeedbackSetting";

const onChange = fn();

const meta = preview.meta({
	component: PracticeFeedbackSetting,
	parameters: { layout: "padded" },
	args: { state: { status: "ready", enabled: true, pending: false, onChange } },
});

/** Space changes the setting without moving focus. A second press restores it. */
export const Default = meta.story({
	render: () => (
		<Stateful<boolean> initial>
			{(enabled, setEnabled) => (
				<PracticeFeedbackSetting
					state={{
						status: "ready",
						enabled,
						pending: false,
						onChange: (next) => {
							onChange(next);
							setEnabled(next);
						},
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		const toggle = canvas.getByRole("switch", { name: "Comments on your work" });
		await expect(toggle).toBeChecked();
		await expect(canvas.getByText(/you still get reviews and private feedback/u)).toBeVisible();
		toggle.focus();
		await userEvent.keyboard(" ");
		await expect(toggle).not.toBeChecked();
		await expect(onChange).toHaveBeenLastCalledWith(false);
		await userEvent.keyboard(" ");
		await expect(toggle).toBeChecked();
		await expect(toggle).toHaveFocus();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: { state: { status: "error", error: undefined, pending: false, onRetry: fn() } },
});

/** The saved value stays, and focus stays, until the change is saved. */
export const Saving = meta.story({
	args: { state: { status: "ready", enabled: true, pending: true, onChange } },
	play: async ({ canvas, userEvent }) => {
		onChange.mockClear();
		const toggle = canvas.getByRole("switch", { name: "Comments on your work" });
		await expect(toggle).toHaveAttribute("aria-busy", "true");
		await userEvent.click(toggle);
		await expect(toggle).toBeChecked();
		await expect(toggle).toHaveFocus();
		await expect(onChange).not.toHaveBeenCalled();
	},
});
