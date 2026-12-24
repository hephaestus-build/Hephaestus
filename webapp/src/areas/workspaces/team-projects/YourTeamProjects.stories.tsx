import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { LeaveTeamProject } from "./LeaveTeamProject";
import { YourTeamProjects } from "./YourTeamProjects";

const retry = fn();

const meta = preview.meta({
	component: YourTeamProjects,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			teams: [
				{ id: "c1000000-0000-4000-8000-000000000001", name: "Wayfinding" },
				{ id: "c1000000-0000-4000-8000-000000000002", name: "Canteen" },
			],
		},
		teamLink: (team) => <a href={`#${team.id}`} />,
	},
});

/** Each team that the reader is in, as a link to its page. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Your team projects" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Team Wayfinding" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Team Canteen" })).toBeVisible();
	},
});

const leave = fn<(teamName: string) => void>();

/** While the team mentor is off no team page opens, but the reader can still leave each team. */
export const MentorOff = meta.story({
	args: {
		leaveWhileOff: (team) => (
			<LeaveTeamProject
				teamName={team.name}
				label={`Leave Team ${team.name}`}
				onLeave={() => leave(team.name)}
			/>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Leave Team Canteen" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Leave Team Canteen?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Leave team" }));
		await expect(leave).toHaveBeenCalledWith("Canteen");
	},
});

/** Most people are in no team project, so there is no heading and no empty box. */
export const Empty = meta.story({
	args: { state: { status: "ready", teams: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Your team projects" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const LoadError = meta.story({
	args: {
		state: {
			status: "error",
			error: new globalThis.Error("Network error"),
			pending: false,
			onRetry: retry,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load your team projects")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
