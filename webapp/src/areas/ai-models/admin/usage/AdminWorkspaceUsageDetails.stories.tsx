import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { story, NOW } from "#screenshot-story";
import { AdminWorkspaceUsageDetails } from "./AdminWorkspaceUsageDetails";
import { usageReport } from "./fixtures";
import { MonthNavigator } from "./MonthNavigator";

const month = "2026-10";
const report = usageReport(month);
const meta = preview.meta({
	component: AdminWorkspaceUsageDetails,
	args: {
		workspace: {
			...report,
			displayName: story.workspaces.orbit.name,
			workspaceSlug: story.workspaces.orbit.slug,
			events: 42,
		},
		detail: { status: "ready", report },
		month,
		now: NOW,
		fx: undefined,
		isCurrentMonth: true,
	},
});

export const ProjectedSpend = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Month to date" }));
		await expect(canvas.getByText(/at month end if the daily average continues/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "Daily" }));
		await expect(canvas.queryByText(/at month end if the daily average continues/u)).toBeNull();
	},
});
export const ByUseAndDay = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "By use" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "By day" })).toBeVisible();
		const disclosure = canvas.getByRole("button", { name: "Daily spend table" });
		await expect(disclosure).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(disclosure);
		await expect(disclosure).toHaveAttribute("aria-expanded", "true");
	},
});

export const WithMonthNavigation = meta.story({
	args: {
		monthControl: (
			<MonthNavigator
				month={month}
				canGoNext={false}
				renderMonthLink={(value, props) => <a {...props} href={`#${value}`} />}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Previous month" })).toHaveAttribute(
			"href",
			"#2026-09",
		);
		await expect(canvas.getByRole("button", { name: "Next month" })).toBeDisabled();
	},
});

export const Loading = meta.story({ args: { detail: { status: "loading" } } });

const retry = fn();
export const Unavailable = meta.story({
	args: { detail: { status: "error", error: { status: 503 }, pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

export const OnAPhone = meta.story({ globals: { viewport: { value: "reflow" } } });
