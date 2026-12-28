import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { ModelAssignment } from "@/api/types.gen";
import { ReviewReadinessBanner } from "./ReviewReadinessBanner";

const readyModel = {
	binding: {
		dataHandlingTier: "IN_HOUSE",
		purpose: "PRACTICE_REVIEW",
		enabled: true,
		ready: true,
		servedTiers: ["IN_HOUSE", "CLOUD", "UNDECLARED"],
	} satisfies ModelAssignment,
};

const meta = preview.meta({
	component: ReviewReadinessBanner,
	parameters: { layout: "padded", chromatic: { viewports: [320, 1440] } },
	args: {
		workspaceSlug: "acme",
		readiness: { enabled: true, model: { status: "ready", ...readyModel } },
	},
});

export const Ready = meta.story({
	play: async ({ canvas }) => {
		const status = canvas.getByRole("note", { name: "Practice review readiness" });
		await expect(status).toHaveTextContent("Reviews can start");
		await expect(status).toHaveTextContent("a review model declared as In-house is ready");
	},
});

/** A provider's model leaves out the members who chose In-house: the banner states the rule, never who they are. */
export const ReadyWithCloudModel = meta.story({
	args: {
		readiness: {
			enabled: true,
			model: {
				status: "ready",
				binding: {
					...readyModel.binding,
					dataHandlingTier: "CLOUD",
					servedTiers: ["CLOUD", "UNDECLARED"],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("note", { name: "Practice review readiness" })).toHaveTextContent(
			"every member except those who chose No AI or In-house",
		);
	},
});

export const Checking = meta.story({
	args: { readiness: { enabled: true, model: { status: "loading" } } },
});

export const Unconfirmed = meta.story({
	args: { readiness: { enabled: true, model: { status: "error" } } },
});

export const Blocked = meta.story({
	args: { readiness: { enabled: true, model: { status: "ready" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("note", { name: "Practice review readiness" })).toHaveTextContent(
			"No review model is ready",
		);
		await expect(canvas.getByRole("link", { name: "Open AI models" })).toHaveAttribute(
			"href",
			"/w/acme/admin/models?purpose=PRACTICE_REVIEW",
		);
	},
});

export const Off = meta.story({
	args: {
		readiness: { enabled: false, model: { status: "ready", ...readyModel } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("note", { name: "Practice review readiness" })).toHaveTextContent(
			"Reviews are off",
		);
		await expect(canvas.getByRole("link", { name: "Open Automated review" })).toHaveAttribute(
			"href",
			"/w/acme/admin/practices/review?section=automated-review",
		);
	},
});
