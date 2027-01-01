import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { SlackDirectMessagesField } from "./SlackDirectMessagesField";

const meta = preview.meta({
	component: SlackDirectMessagesField,
	parameters: { layout: "padded" },
	args: {
		slackWorkspaceName: "Alpha Slack",
		allowed: false,
		canAllow: true,
		pending: false,
		onChange: fn(),
	},
});

export const Off = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const choice = canvas.getByRole("switch", {
			name: "Hephaestus can message me first in Alpha Slack",
		});
		await expect(choice).not.toBeChecked();
		await userEvent.click(choice);
		await expect(args.onChange).toHaveBeenCalledWith(true);
	},
});
export const On = meta.story({
	args: { allowed: true },
	play: async ({ canvas, userEvent, args }) => {
		const choice = canvas.getByRole("switch");
		await expect(choice).toBeChecked();
		await userEvent.click(choice);
		await expect(args.onChange).toHaveBeenCalledWith(false);
	},
});
export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch")).toHaveAttribute("aria-busy", "true");
	},
});
export const CannotVerifyConnection = meta.story({
	args: { canAllow: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch")).toBeDisabled();
	},
});
export const SaveFailed = meta.story({
	args: { allowed: true, error: { status: 503 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your change was not saved")).toBeVisible();
	},
});
export const Narrow = meta.story({
	decorators: [
		(Story) => (
			<div className="w-80 max-w-full">
				<Story />
			</div>
		),
	],
	play: async () => {
		await expectNoPageOverflow();
	},
});
