import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";

import { SlackPersonalContextField } from "./SlackPersonalContextField";

const meta = preview.meta({
	component: SlackPersonalContextField,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	decorators: [
		(Story) => (
			<div className="max-w-2xl">
				<Story />
			</div>
		),
	],
	args: {
		workspaceSlug: "hephaestustest",
		slackWorkspaceName: "hephaestus-test",
		grantedAt: daysBefore(4),
		pending: false,
		onRevoke: fn(),
	},
});

const SWITCH = { name: "Use my personal context in Slack DMs with hephaestus-test" };

/** On since the day the person turned it on. Turning it off is one action. */
export const On = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/^On since /u)).toBeVisible();
		await expect(canvas.getByRole("switch", SWITCH)).toHaveAccessibleDescription(
			/Hephaestus does not use this yet\./u,
		);
		await userEvent.click(canvas.getByRole("switch", SWITCH));
		await expect(args.onRevoke).toHaveBeenCalledOnce();
	},
});

/** The withdrawal is on its way to the server. The switch stays on until the server has it. */
export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		const control = canvas.getByRole("switch", SWITCH);
		await expect(control).toHaveAttribute("aria-busy", "true");
		await expect(control).toBeChecked();
	},
});

/** The withdrawal failed, so the grant is still there and the person can try again. */
export const SaveFailed = meta.story({
	args: { error: { status: 503 } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Your change was not saved")).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", SWITCH));
		await expect(args.onRevoke).toHaveBeenCalledOnce();
	},
});

/** At 320 px, the label, the switch and the text stay on the page. */
export const Narrow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
