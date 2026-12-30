import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { openPull } from "@/integrations/items/token-examples";
import { issue } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { WorkContent, type WorkContentProps } from "./WorkContent";

const author = {
	id: 51,
	login: "ari-r",
	reference: exampleReference({
		...openPull.origin,
		id: "51",
		kind: "person",
		title: "Ari Rowan",
		nativeLabel: "ari-r",
		url: "https://code.example.org/ari-r",
	}),
};
const labels = [
	{
		id: 1,
		color: "d73a4a",
		reference: exampleReference({ ...openPull.origin, kind: "scm.label", id: "1", title: "bug" }),
	},
	{
		id: 2,
		color: "b8e3ff",
		reference: exampleReference({
			...openPull.origin,
			kind: "scm.label",
			id: "2",
			title: "route editor",
		}),
	},
];
const detail = {
	work: {
		id: 18,
		type: "PULL_REQUEST",
		state: "OPEN",
		isDraft: false,
		reference: openPull,
		author,
		createdAt: daysBefore(2),
		updatedAt: hoursBefore(3),
		checks: "SUCCESS",
		reviewDecision: "APPROVED",
		reviewers: [
			{
				state: "APPROVED",
				user: {
					id: 52,
					login: "casey",
					reference: exampleReference({
						...openPull.origin,
						kind: "person",
						title: "Casey Park",
						nativeLabel: "casey",
						id: "52",
						url: "https://code.example.org/casey",
					}),
				},
			},
			{
				state: "COMMENTED",
				user: { id: 53, login: "private", reference: { availability: "UNAVAILABLE" } },
			},
		],
	},
	sourceBranch: "fix/save-last-stop",
	targetBranch: "main",
	labels,
	body: "The route editor dropped the last stop when you saved a route without a return trip. It now saves every stop in the order you added it.\n\n## How to check\n\n1. Add two stops and select **Save route**.\n2. Reload the page. Both stops should still be on the map.",
} satisfies WorkContentProps["detail"];

const meta = preview.meta({
	component: WorkContent,
	args: { detail, level: 2 },
	parameters: { layout: "padded" },
});
export const PullRequest = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("All checks have passed")).toBeVisible();
		await expect(canvas.getByText("Changes approved")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Casey Park/u })).toHaveAttribute(
			"href",
			"https://code.example.org/casey",
		);
		await expect(canvas.getByTitle("Approved")).toBeVisible();
		await expect(canvas.queryByText("private")).toBeNull();
		await expect(canvas.getByText("Ari Rowan").closest("[data-agent-hidden]")).not.toBeNull();
		await expect(
			await canvas.findByRole("heading", { name: "How to check", level: 3 }),
		).toBeVisible();
	},
});
export const Issue = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(detail.sourceBranch)).toBeNull();
		await expect(canvas.queryByText(detail.targetBranch)).toBeNull();
	},
	args: {
		detail: {
			work: {
				id: 41,
				reference: issue,
				type: "ISSUE",
				state: "OPEN",
				isDraft: false,
				author,
				createdAt: hoursBefore(2),
			},
			labels,
			sourceBranch: detail.sourceBranch,
			targetBranch: detail.targetBranch,
			body: "After I save a route and reload the page, the last stop disappears. I can reproduce this with two stops.",
		},
		level: 3,
	},
});
export const Reflow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	args: {
		detail: {
			...detail,
			sourceBranch: "fix/keep-the-last-stop-when-reloading-a-saved-route-without-a-return-trip",
			work: { ...detail.work, checks: "FAILURE", reviewDecision: "CHANGES_REQUESTED" },
		},
		level: 3,
	},
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("heading", { name: "How to check", level: 4 }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const SourceOnly = meta.story({
	args: {
		detail: {
			work: { id: 18, type: "PULL_REQUEST", reference: openPull, state: "OPEN", isDraft: false },
			labels: [],
			sourceBranch: detail.sourceBranch,
		},
		level: 3,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Source branch")).toBeVisible();
		await expect(canvas.queryByText("→")).toBeNull();
	},
});
export const Removed = meta.story({
	args: {
		detail: {
			...detail,
			work: { ...detail.work, reference: { ...openPull, availability: "REMOVED" } },
		},
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});
