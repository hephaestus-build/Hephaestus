import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";

import { TEST_ROWS } from "./workflow-tests-story-data";
import { WorkflowTests } from "./WorkflowTests";

const meta = preview.meta({
	component: WorkflowTests,
	args: {
		state: "ready",
		rows: TEST_ROWS,
		version: "Version 4",
		comparing: true,
		running: false,
		addTestCase: <Button variant="outline">Add test case</Button>,
		onRun: fn(),
	},
});

/** A draft against the version in use: what it breaks comes first in the counts. */
export const Comparing = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("table", { name: "Test cases" })).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Version in use" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Run tests" }));
		await expect(args.onRun).toHaveBeenCalledOnce();
	},
});

/** The version in use has nothing to compare with: each row is right or wrong. */
export const VersionInUse = meta.story({
	args: {
		comparing: false,
		rows: TEST_ROWS.slice(0, 4).map((row, index) => ({
			...row,
			inUse: undefined,
			reading: index % 2 === 0 ? "WRONG" : "RIGHT",
		})),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Actual outcome" })).toBeVisible();
		await expect(canvas.queryByRole("columnheader", { name: "Version in use" })).toBeNull();
	},
});

export const Estimating = meta.story({
	args: { estimating: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Estimating cost/u })).toBeVisible();
	},
});

export const Running = meta.story({
	args: {
		running: true,
		rows: TEST_ROWS.map((row, index) =>
			index < 3
				? { ...row, tested: { running: true, incomplete: false }, reading: "INCOMPLETE" }
				: row,
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Running tests/u })).toBeVisible();
	},
});

export const SomeDidNotStart = meta.story({
	args: {
		refused: [
			{
				id: "case-6",
				testCase: "Move the docs build #455",
				practice: "Test the change",
				reason: "You no longer have access to this work.",
			},
		],
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: { error: "The workspace’s AI budget for this month is used up." },
});

export const Loading = meta.story({ args: { state: "loading", rows: [] } });

export const Empty = meta.story({
	args: { rows: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No test cases yet" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Add test case" })).toBeVisible();
	},
});

/** An admin who cannot run tests now reads the checks without the action. */
export const ReadOnly = meta.story({
	args: { onRun: undefined, addTestCase: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Run tests" })).toBeNull();
	},
});

export const NarrowViewport = meta.story({ globals: { viewport: { value: "reflow" } } });
