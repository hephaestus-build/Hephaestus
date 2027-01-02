import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import type { OpenFinding } from "@/api/types.gen";
import { reviewItem, trackerIssue } from "@/mocks/fixtures/review-items";
import { daysBefore } from "@/stories/story-clock";

import { OpenFindings } from "./OpenFindings";

function finding(id: string, fields: Partial<OpenFinding> = {}): OpenFinding {
	return {
		id,
		versionId: `version-${id}`,
		reviewId: `review-${id}`,
		work: reviewItem,
		kind: "NEGATIVE",
		severity: "MAJOR",
		statement: "No test covers the lookup when a member has left the workspace.",
		entries: ["testing-your-changes"],
		explainsCheck: true,
		recordedAt: daysBefore(1),
		...fields,
	};
}

const PAGE = { status: "ready", hasMore: false, isLoadingMore: false, onLoadMore: fn() } as const;

const meta = preview.meta({
	component: OpenFindings,
	parameters: { layout: "padded" },
	args: {
		workspaceSlug: "aet",
		about: "Testing your changes",
		state: {
			...PAGE,
			rows: [
				finding("1"),
				finding("2", {
					work: trackerIssue,
					kind: "POSITIVE",
					severity: undefined,
					statement: "The issue names the test that fails without the change.",
					recordedAt: daysBefore(3),
				}),
			],
		},
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Findings: Testing your changes" });
		await expect(list.children).toHaveLength(2);
		await expect(canvas.getByText("Major")).toBeVisible();
		await expect(canvas.getByText("Strength")).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: /^Open review of /u })).toHaveLength(2);
	},
});

export const Empty = meta.story({
	args: { state: { ...PAGE, rows: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open Findings")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading Findings…");
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("No connection"), pending: false, onRetry },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the Findings")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry|try again/iu }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
