import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { StartEmergencyAccess } from "./StartEmergencyAccess";

const meta = preview.meta({
	component: StartEmergencyAccess,
	args: {
		organization: { name: "North College", host: "north.example.org" },
		workspaces: { status: "ready", workspaces: [{ id: 7, name: "Research", slug: "research" }] },
		pending: false,
		onStart: fn(),
		onCancel: fn(),
	},
});
export const Default = meta.story({
	play: async ({ canvas, args }) => {
		const start = canvas.getByRole("button", { name: "Start emergency access" });
		await expect(start).toBeDisabled();
		await userEvent.click(canvas.getByRole("combobox"));
		await userEvent.click(await screen.findByRole("option", { name: /Research/u }));
		await expect(start).toBeDisabled();
		await userEvent.type(canvas.getByLabelText("Reason for access"), "Restore the team owner");
		await userEvent.click(start);
		await expect(args.onStart).toHaveBeenCalledWith(7, "Restore the team owner");
	},
});
export const Loading = meta.story({ args: { workspaces: { status: "loading" } } });
export const Empty = meta.story({ args: { workspaces: { status: "ready", workspaces: [] } } });
export const Failed = meta.story({
	args: {
		workspaces: {
			status: "error",
			error: new Error("Unavailable"),
			pending: false,
			onRetry: fn(),
		},
	},
});
export const Starting = meta.story({ args: { pending: true } });
export const Refused = meta.story({
	args: { error: "We could not start emergency access. Try again." },
});
