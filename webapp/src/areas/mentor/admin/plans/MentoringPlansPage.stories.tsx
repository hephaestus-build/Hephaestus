import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import { DRAFT_PLAN, PLAN_SUMMARIES } from "./fixtures";
import { MentoringPlansPage } from "./MentoringPlansPage";

const meta = preview.meta({
	decorators: [withStandardPage],
	component: MentoringPlansPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		workspaceSlug: "acme",
		state: { status: "ready", plans: PLAN_SUMMARIES },
		creating: false,
		onCreate: fn(),
	},
});

/** Each plan shows its state and who it is for. A draft can have no name. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Final project plan/u })).toHaveAttribute(
			"href",
			`/w/acme/admin/mentoring-plans/${DRAFT_PLAN.id}`,
		);
		await expect(canvas.getByRole("link", { name: /Plan without a name/u })).toHaveTextContent(
			"Withdrawn",
		);
	},
});

/** A name starts a plan. */
export const CreateAPlan = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Create plan" })).toBeDisabled();
		await userEvent.type(canvas.getByRole("textbox", { name: "Plan name" }), " Spring project ");
		await userEvent.keyboard("{Enter}");
		await expect(args.onCreate).toHaveBeenCalledWith("Spring project");
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", plans: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No mentoring plans yet" })).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: "Plan name" })).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Create plan" })).toBeNull();
	},
});
