import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { SetupSteps } from "~/components/options/SetupSteps";
import { expectNoHorizontalOverflow } from "~/stories/reflow";

const meta = preview.meta({
	component: SetupSteps,
	tags: ["autodocs"],
	args: { current: "connect" },
});

export const Connect = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Connect").closest("li")).toHaveAttribute("aria-current", "step");
	},
});

export const SignIn = meta.story({
	args: { current: "sign-in" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Connect").closest("li")).toHaveTextContent("Connect (done)");
		await expect(canvas.getByText("Sign in").closest("li")).toHaveAttribute("aria-current", "step");
	},
});

export const AllowASite = meta.story({
	args: { current: "sites" },
	parameters: { reflow: true },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Allow a site").closest("li")).toHaveAttribute(
			"aria-current",
			"step",
		);
		await expectNoHorizontalOverflow(canvasElement);
	},
});
