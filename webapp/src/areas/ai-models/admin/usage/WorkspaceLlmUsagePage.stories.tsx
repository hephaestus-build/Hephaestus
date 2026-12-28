import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withSettingsTab } from "@/stories/workspace-settings";
import { resourceReport, resources } from "./resource-fixtures";

import { PAGE_LABELS } from "@/lib/navigation-labels";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";
import { STORY_NOW } from "@/stories/story-clock";

import { STORY_MONTH, usageReport, withMonthTotals, withOwnProvider } from "./fixtures";
import { WorkspaceLlmUsagePage } from "./WorkspaceLlmUsagePage";

// The report's own states are `WorkspaceUsageReport.stories.tsx`; this file pins what the page adds
// around it: the month navigation, and the states before a report exists.

const capped = withOwnProvider(usageReport());

const meta = preview.meta({
	component: WorkspaceLlmUsagePage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		month: STORY_MONTH,
		isCurrentMonth: true,
		canGoNext: false,
		workspaceSlug: "acme",
		view: { status: "ready", report: capped },
		now: new Date(STORY_NOW),
		onEditOwnProviderCap: fn(),
	},
});

export const Ready = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "All numbers" }));
		await expect(
			canvas.getByRole("heading", { name: PAGE_LABELS["workspace-ai-usage"] }),
		).toBeVisible();
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toStrictEqual(["Spend this month", "By run type", "By day"]);
		canvas.getByRole("region", { name: "Spend this month" });
	},
});

export const Loading = meta.story({
	args: { view: { status: "loading" } },
	play: async ({ canvas }) => {
		const table = await canvas.findByRole("table", { name: "AI spend by run type" });
		await expect(table.closest("[aria-busy]")).toHaveAttribute("aria-busy", "true");
		// The skeleton must not claim the landmarks the report will own.
		await expect(canvas.queryByRole("region", { name: /spend/u })).toBeNull();
	},
});

export const RetryableServerError = meta.story({
	args: {
		view: {
			status: "error",
			pending: false,
			error: { status: 500, detail: "We could not build the usage report." },
			onRetry: fn(),
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		const { view } = args;
		await expect(view.status === "error" && view.onRetry).toHaveBeenCalledOnce();
	},
});

export const ForbiddenError = meta.story({
	args: {
		view: {
			status: "error",
			pending: false,
			error: { status: 403, detail: "Workspace admin access is required." },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

export const MobileReflow = meta.story({
	args: {
		view: {
			status: "ready",
			report: {
				...withMonthTotals(capped, {
					instanceTotalCostUsd: 25.0142,
					ownProviderTotalCostUsd: 10.12,
				}),
				instanceBudgetVerdict: "EXHAUSTED",
				instancePaused: true,
				ownProviderBudgetVerdict: "EXHAUSTED",
				ownProviderPaused: true,
			},
		},
	},
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 375, 768, 1024] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "All numbers" }));
		await expectNoPageOverflow();
		await expectTablesScrollInPlace(canvasElement);
	},
});

export const Resources = meta.story({
	decorators: [withSettingsTab("workspace-ai-usage", "acme")],
	args: { resources, view: { status: "ready", report: resourceReport } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "AI spend by purpose" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "All numbers" })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
	},
});
