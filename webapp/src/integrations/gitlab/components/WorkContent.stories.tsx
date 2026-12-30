import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { merge, sam } from "@/integrations/items/token-examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { WorkContent, type WorkContentProps } from "./WorkContent";

const work = {
	id: 18,
	type: "PULL_REQUEST",
	state: "OPEN",
	isDraft: false,
	reference: merge,
	author: { id: 7, login: "sam-l", reference: { ...sam, nativeLabel: "sam-l", title: "Sam Lee" } },
	createdAt: daysBefore(1),
	updatedAt: hoursBefore(1),
} satisfies WorkContentProps["detail"]["work"];
const detail = {
	work: { ...work, checks: "PENDING", reviewDecision: "REVIEW_REQUIRED" },
	sourceBranch: "routes/restore-on-reload",
	targetBranch: "main",
	pipelineStatus: "running",
	labels: [
		{
			id: 1,
			color: "6941ab",
			reference: exampleReference({
				...merge.origin,
				id: "1",
				kind: "scm.label",
				title: "type::bug",
			}),
		},
		{
			id: 2,
			color: "1f75cb",
			reference: exampleReference({
				...merge.origin,
				id: "2",
				kind: "scm.label",
				title: "group::maps",
			}),
		},
	],
	body: "Reloading a saved route used to open a blank map. The editor now reads the route ID from the address before it loads the stops.\n\n## Test plan\n\n- Reload a saved route with three stops.\n- Open the same address in a new tab and check the stop order.",
} satisfies WorkContentProps["detail"];
const meta = preview.meta({
	component: WorkContent,
	args: { detail, level: 2 },
	parameters: { layout: "padded" },
});
export const MergeRequest = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Pipeline running")).toBeVisible();
		await expect(canvas.queryByText("Pipeline pending")).toBeNull();
		await expect(canvas.getByText("Awaiting review")).toBeVisible();
		await expect(await canvas.findByRole("heading", { name: "Test plan", level: 3 })).toBeVisible();
	},
});
export const Issue = meta.story({
	args: {
		level: 3,
		detail: {
			work: {
				...work,
				id: 42,
				type: "ISSUE",
				reference: exampleReference({
					...merge.origin,
					kind: "scm.issue",
					id: "42",
					nativeLabel: "#42",
					title: "The map clears after a reload",
				}),
			},
			labels: detail.labels,
			body: "When I reload a saved route, I see an empty map. The address still has the route ID.",
		},
	},
});
export const ChecksOnly = meta.story({
	args: {
		detail: { work: { ...work, checks: "NO_PIPELINE" }, labels: [], targetBranch: "main" },
		level: 3,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No pipeline")).toBeVisible();
		await expect(canvas.getByText("Target branch")).toBeVisible();
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});
export const UnknownPipeline = meta.story({
	args: { detail: { work, labels: [], pipelineStatus: "UNKNOWN" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Pipeline status unknown")).toBeVisible();
	},
});
export const Reflow = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	args: {
		detail: {
			...detail,
			work: { ...work, reviewDecision: "CHANGES_REQUESTED" },
			pipelineStatus: "failed",
			sourceBranch: "routes/restore-every-stop-in-the-original-order-after-the-map-reloads",
		},
		level: 3,
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("heading", { name: "Test plan", level: 4 })).toBeVisible();
		await expectNoPageOverflow();
	},
});
export const Unavailable = meta.story({
	args: { detail: { ...detail, work: { ...work, reference: { availability: "UNAVAILABLE" } } } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});
