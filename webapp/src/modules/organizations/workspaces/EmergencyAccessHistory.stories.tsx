import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { EmergencyAccessHistory } from "./EmergencyAccessHistory";

const grant = {
	id: 1,
	workspaceId: 52,
	actorId: 7,
	actorName: "Grace Hopper",
	reason: "Restore the team owner",
	startedAt: new Date("2027-01-01T13:30:00Z"),
	expiresAt: new Date("2027-01-01T14:30:00Z"),
};
const meta = preview.meta({
	component: EmergencyAccessHistory,
	args: {
		teams: [{ id: 52, displayName: "Research", workspaceSlug: "team" }],
		selected: 52,
		onSelect: fn(),
		history: {
			status: "ready",
			grants: [grant, { ...grant, id: 2, endedAt: new Date("2027-01-01T13:45:00Z") }],
		},
	},
});
export const History = meta.story({});
export const DeletedAccount = meta.story({
	args: {
		history: {
			status: "ready",
			grants: [
				{
					...grant,
					actorId: undefined,
					actorName: undefined,
					reason: undefined,
					endedAt: new Date("2027-01-01T13:45:00Z"),
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Deleted account")).toBeVisible();
		await expect(canvas.queryByText(grant.reason)).not.toBeInTheDocument();
	},
});
export const ChooseTeam = meta.story({
	args: { selected: undefined },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Workspace" }));
		await userEvent.click(await screen.findByRole("option", { name: /Research/u }));
		await expect(args.onSelect).toHaveBeenCalledWith(52);
	},
});
export const Loading = meta.story({ args: { history: { status: "loading" } } });
export const Empty = meta.story({ args: { history: { status: "ready", grants: [] } } });
export const Unavailable = meta.story({
	args: {
		history: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});
