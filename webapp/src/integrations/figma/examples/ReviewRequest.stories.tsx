import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import {
	reviewRequest,
	branch,
	changes,
	approved,
	renewed,
} from "@/integrations/figma/foundations/fixtures";
import { ReviewRequest } from "./ReviewRequest";

const meta = preview.meta({
	component: ReviewRequest,
	parameters: { layout: "padded" },
	decorators: [caption("ReviewRequest")],
	args: { branch: { ...branch, state: "CHANGES_SUGGESTED" }, request: changes },
});
export const Default = meta.story({});
export const Waiting = meta.story({
	args: { branch: { ...branch, state: "IN_REVIEW" }, request: reviewRequest },
});
export const RequestAnotherReview = meta.story({
	args: { branch: { ...branch, state: "IN_REVIEW" }, request: renewed },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText(renewed.message)).toBeVisible();
		const request = canvasElement.querySelector("time");
		await expect(request).toHaveAttribute("datetime", renewed.requestedAt.toISOString());
		await expect(renewed.requestedAt.getTime()).toBeGreaterThan(changes.reply.at.getTime());
		await expect(approved.reply.at.getTime()).toBeGreaterThan(renewed.requestedAt.getTime());
	},
});
export const Approved = meta.story({
	args: { branch: { ...branch, state: "APPROVED" }, request: approved },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
