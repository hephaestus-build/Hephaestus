import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspaceSupportResourcesSection } from "./WorkspaceSupportResourcesSection";

const LABEL = "This workspace’s support resources";

const meta = preview.meta({
	component: WorkspaceSupportResourcesSection,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			pending: false,
			resources: {
				text: "Ask the team's trusted contact: https://example.org/team",
				source: "WORKSPACE",
			},
		},
		onSave: fn(),
	},
});

/** Emptying the workspace's own text sends null, so the instance's applies again. */
export const OwnText = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.clear(canvas.getByLabelText(LABEL));
		await userEvent.type(canvas.getByLabelText(LABEL), "  ");
		await expect(canvas.getByRole("button", { name: "Save" })).toHaveAttribute(
			"data-agent-confirm",
			"Saves the support resources of this workspace.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(args.onSave).toHaveBeenCalledWith(null);
	},
});

/** The instance's text applies: the field is empty and shows what members read now. */
export const InstanceText = meta.story({
	args: {
		state: {
			status: "ready",
			pending: false,
			resources: {
				text: "Talk to the student counselling service: https://example.org/help",
				source: "INSTANCE",
			},
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByLabelText(LABEL)).toHaveValue("");
		await expect(canvas.getByText("Members read the instance’s text now:")).toBeVisible();
		await userEvent.type(canvas.getByLabelText(LABEL), "Ask Dana");
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(args.onSave).toHaveBeenCalledWith("Ask Dana");
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", pending: false, resources: {} } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Neither this workspace nor the instance has support resources yet."),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Save" })).toBeNull();
	},
});

export const Failed = meta.story({
	args: {
		state: { pending: false, status: "error", error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Retry/u })).toBeVisible();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
});
