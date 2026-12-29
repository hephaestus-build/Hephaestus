import preview from "#.storybook/preview";
import { NOW } from "#screenshot-story";
import { usageReport } from "./fixtures";
import WorkspaceUsageTrend from "./WorkspaceUsageTrend";

const meta = preview.meta({
	component: WorkspaceUsageTrend,
	args: { report: usageReport("2026-10"), purse: "SHARED", now: NOW },
});
export const Daily = meta.story({ args: { daily: true } });
export const MonthToDate = meta.story();
