import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import { DRAFT_PROGRAM, PROGRAM_SUMMARIES } from "./program-examples";
import { ProgramsPage } from "./ProgramsPage";

const meta = preview.meta({
	decorators: [withStandardPage],
	component: ProgramsPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		workspaceSlug: "acme",
		state: { status: "ready", programs: PROGRAM_SUMMARIES },
		creating: false,
		onCreate: fn(),
	},
});

/** Each program shows its state and who it is for. A draft can have no name. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Final project/u })).toHaveAttribute(
			"href",
			`/w/acme/admin/plans/programs/${DRAFT_PROGRAM.id}`,
		);
		await expect(canvas.getByRole("link", { name: /Program without a name/u })).toHaveTextContent(
			"Withdrawn",
		);
	},
});

/** A name starts a program. */
export const CreateAProgram = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Create program" })).toBeDisabled();
		await userEvent.type(canvas.getByRole("textbox", { name: "Program name" }), " Spring project ");
		await userEvent.keyboard("{Enter}");
		await expect(args.onCreate).toHaveBeenCalledWith("Spring project");
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", programs: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No programs yet" })).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: "Program name" })).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Create program" })).toBeNull();
	},
});
