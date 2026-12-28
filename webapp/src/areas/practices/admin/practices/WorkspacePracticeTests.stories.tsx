import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspacePracticeTests } from "./WorkspacePracticeTests";

const ownTrialId = "10ca80b6-1815-44bc-838e-b161249d349a";
const meta = preview.meta({
	component: WorkspacePracticeTests,
	parameters: { layout: "padded" },
	args: {
		state: {
			status: "ready",
			tests: [
				{
					version: 7,
					status: "COMPLETED",
					ownTrialId,
					costUsd: "0.05",
					createdAt: new Date("2026-10-19T13:00:00Z"),
				},
				{ version: 6, status: "CANCELLED", createdAt: new Date("2026-10-16T13:00:00Z") },
			],
			hasNext: true,
		},
		page: 0,
		onPageChange: fn(),
		onStart: fn(),
		onOpen: fn(),
	},
});

export const History = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("link", { name: "Version 6" })).toBeNull();
		await userEvent.click(canvas.getByText("Version 7"));
		await expect(args.onOpen).toHaveBeenCalledWith(ownTrialId);
		await userEvent.click(canvas.getByRole("button", { name: "Show earlier tests" }));
		await expect(args.onPageChange).toHaveBeenCalledWith(1);
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", tests: [], hasNext: false } },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
