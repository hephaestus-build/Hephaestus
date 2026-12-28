import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { mentoringTabs } from "@/stories/mentoring-page-parts";

import { DRAFT_PLAN, PLAN_SUMMARIES } from "./fixtures";
import { MentoringPlansPage } from "./MentoringPlansPage";

const meta = preview.meta({
	decorators: [withStandardPage],
	component: MentoringPlansPage,
	parameters: { layout: "fullscreen", router: { initialUrl: "/w/acme/admin/mentoring-plans" } },
	tags: ["page"],
	args: {
		workspaceSlug: "acme",
		tabs: mentoringTabs,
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
		await expect(canvas.getByRole("link", { name: /Untitled plan/u })).toHaveTextContent(
			"Withdrawn",
		);
		await expect(canvas.getByRole("link", { name: /Final project plan/u })).toHaveTextContent(
			"3 milestones",
		);
		await expect(canvas.getByText(/4 January.*26 February 2027/u)).toBeVisible();
		const published = canvas.getByRole("link", { name: /First weeks in the team/u });
		await expect(published).toHaveTextContent("2 milestones");
		await expect(published).toHaveTextContent("Ada Lovelace and Grace Hopper");
		await expect(published).toHaveTextContent("1 problem in the draft");
	},
});

/** A name starts a plan. */
export const CreateAPlan = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add a plan" }));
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
		await expect(
			canvas.getByText(
				"Create a plan to set milestones for your workspace. Create a plan to set milestones for your workspace. Only workspace admins can see drafts.",
			),
		).toBeVisible();

		await expect(canvas.getByRole("button", { name: "Add a plan" })).toBeVisible();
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

export const MissingRecipients = meta.story({
	args: {
		state: {
			status: "ready",
			plans: [
				...PLAN_SUMMARIES,
				{
					id: "a5dc689b-1e6e-4388-aa9b-edaf49ba7a0e",
					name: "First release",
					status: "DRAFT",
					audience: "NAMED_PEOPLE",
					draftMilestones: 2,
					draftProblems: 0,
					people: [],
					updatedAt: new Date("2026-10-19T13:00:00Z"),
				},
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByText("Needs attention (3)"));
		await expect(canvas.getByText("No one selected")).toBeVisible();
		await expect(canvas.queryByText("Final project plan")).toBeNull();
		await userEvent.click(canvas.getByText("All plans"));
		await expect(canvas.getByText("Final project plan")).toBeVisible();
	},
});
