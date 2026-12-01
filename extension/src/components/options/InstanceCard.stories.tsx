import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { InstanceCard } from "~/components/options/InstanceCard";

const meta = preview.meta({
	component: InstanceCard,
	tags: ["autodocs"],
	args: { host: "hephaestus.build", hosted: true, disconnecting: false, onDisconnect: fn() },
});

export const Hosted = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("Hosted Hephaestus")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Change instance…" }));
		await userEvent.click(canvas.getByRole("button", { name: "Stay connected" }));
		await expect(args.onDisconnect).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Change instance…" }));
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect" }));
		await expect(args.onDisconnect).toHaveBeenCalledOnce();
	},
});

export const SelfHosted = meta.story({
	args: { host: "hephaestus.lrz.example", hosted: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Self-hosted instance")).toBeVisible();
	},
});

export const Disconnecting = meta.story({
	args: { disconnecting: true },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Change instance…" }));
		await expect(canvas.getByRole("button", { name: "Disconnecting…" })).toBeDisabled();
	},
});
