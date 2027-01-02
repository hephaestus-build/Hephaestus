import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { OrganizationLimitAlert } from "./OrganizationLimitAlert";

const meta = preview.meta({
	component: OrganizationLimitAlert,
	parameters: { layout: "padded" },
	args: { month: "2026-07" },
});

export const Paused = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(/organization admin raises/u);
	},
});
