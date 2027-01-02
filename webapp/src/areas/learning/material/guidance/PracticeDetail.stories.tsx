import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { OPENS_PRACTICE_PROFILE } from "@/modules/platform/navigation/shared/open-confirmation";
import { bundledGuidance, bundledPractice } from "@/stories/practice-guidance-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { PracticeDetail } from "./PracticeDetail";

const practice = {
	...bundledPractice,
	slug: bundledGuidance.practiceSlug,
	name: "Scope one reviewable change",
	group: { slug: "changes", name: "Code changes", icon: null, color: null },
};
const meta = preview.meta({
	component: PracticeDetail,
	parameters: { layout: "padded" },
	args: {
		workspaceSlug: "acme",
		practiceSlug: practice.slug,
		canManage: false,
		state: { status: "ready", practice, guidance: bundledGuidance },
	},
});
export const Member = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: practice.name })).toBeVisible();
		const profile = canvas.getByRole("link", { name: "View in your practice profile" });
		await expect(profile).toHaveAttribute("href", expect.stringContaining("/w/acme/practices?"));
		// The profile records a read when it loads, so a browser assistant asks first (ADR 0170).
		await expect(profile).toHaveAttribute("data-agent-confirm", OPENS_PRACTICE_PROFILE);
		await expect(canvas.queryByRole("link", { name: "Practice setup" })).toBeNull();
		await expect(canvas.getByText(practice.whyItMatters)).toBeVisible();
	},
});
export const Admin = meta.story({
	args: { canManage: true },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Practice setup" })).toHaveAttribute(
			"href",
			expect.stringContaining("/w/acme/admin/practices?"),
		);
		await expectNoPageOverflow();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: { state: { status: "ready" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/This practice is unavailable/u)).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
export const DifferentPractice = meta.story({
	args: { practiceSlug: "another-practice" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(practice.name)).toBeNull();
		await expect(canvas.queryByText(practice.whyItMatters)).toBeNull();
	},
});
export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});
