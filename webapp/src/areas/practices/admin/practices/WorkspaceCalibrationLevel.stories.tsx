import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import type { Comparison, VersionTest } from "./calibration";
import { plan, report, finished, savedCase, restrictedCase } from "./calibration-fixtures";
import {
	WorkspaceCalibrationLevel,
	type WorkspaceCalibrationLevelProps,
} from "./WorkspaceCalibrationLevel";
import type { WorkspaceSavedCasesProps } from "./WorkspaceSavedCases";

type Ready = Extract<WorkspaceCalibrationLevelProps["state"], { status: "ready" }>;
const ready = (view: Ready["view"], refusal?: Ready["refusal"]): Ready => ({
	status: "ready",
	view,
	refusal,
});
const onStart = fn();
const quote = {
	kind: "plan" as const,
	plan,
	onStart,
	onEdit: fn(),
	selection: {
		cases: [savedCase],
		versions: [
			{
				title: "Version 3 · Standard",
				practiceSlug: "test",
				versionId: "42",
				name: "Describe the test",
			},
		],
		onSave: fn(),
		onPlan: fn(),
		onEditNote: fn(),
		onDelete: fn(),
	} satisfies WorkspaceSavedCasesProps,
};
const results = (changes: Partial<Comparison> = {}) =>
	ready({ kind: "report", report: { ...report, ...changes } });
const meta = preview.meta({
	component: WorkspaceCalibrationLevel,
	tags: ["autodocs"],
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: {
			behind: [
				{ depth: 0, label: "Practice setup" },
				{ depth: 1, label: "Describe the test" },
			],
			onClose: fn(),
		},
		action: "Compare versions",
		state: ready(quote),
	},
	argTypes: { state: { control: false }, path: { control: false } },
	render: (args) => (
		<InLevelStack entry={{ kind: "calibration", id: "test" }} path={args.path}>
			{(level) => <WorkspaceCalibrationLevel {...args} {...level} />}
		</InLevelStack>
	),
});

export const Plan = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByText(/about \$0.65/u));
		await expect(
			screen.getByRole("heading", { name: /Keep the cart.*#52.*GitHub.*d543a2f/u }),
		).toBeVisible();
		await expect(onStart).not.toHaveBeenCalled();
		await userEvent.click(screen.getByRole("button", { name: "Start tests" }));
		await expect(onStart).toHaveBeenCalledOnce();
	},
});
export const TestWorkflow = meta.story({
	args: {
		action: "Test workflow",
		state: ready({ kind: "cases", selection: quote.selection }),
	},
});
export const NoEstimate = meta.story({
	args: {
		action: "Test workflow",
		state: ready({
			...quote,
			plan: { ...plan, estimatedCost: undefined, versions: plan.versions.slice(1) },
		}),
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("No cost estimate is available."));
		await expect(screen.getByRole("button", { name: "Start test" })).toBeEnabled();
	},
});
export const Starting = meta.story({ args: { state: ready({ ...quote, starting: true }) } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const LoadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
export const NoAccess = meta.story({
	args: { state: ready({ kind: "unavailable", onChoose: fn() }) },
});
export const Restricted = meta.story({
	args: { state: results({ saved: restrictedCase }) },
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(panel).toHaveTextContent("Work unavailable");
		await expect(panel).toHaveTextContent("The test instructions should name a browser.");
		await expect(panel).not.toHaveTextContent(/d543a2f|#52|Keep the cart/u);
	},
});
export const Expired = meta.story({
	args: { state: results({ saved: { ...savedCase, expiresAt: minutesBefore(1) } }) },
	play: async () => {
		await expectSettledVisible(await screen.findByText(/saved work is unavailable/u));
		const panel = await settledDrawerPanel();
		await expect(panel).not.toHaveTextContent(/browser/u);
		await expect(screen.queryByText("The test instructions should name a browser.")).toBeNull();
		await expect(screen.queryByText("The instructions leave out the browser.")).toBeNull();
		await expect(screen.queryByText(/Open the settings/u)).toBeNull();
	},
});
export const Refused = meta.story({
	args: { state: ready(quote, "The remaining budget does not cover these tests.") },
	play: async () => {
		await expectSettledVisible(await screen.findByText(/remaining budget/u));
		await expect(screen.getByRole("button", { name: "Start tests" })).toBeEnabled();
	},
});
const second: VersionTest = {
	title: "Version 3 · Standard",
	name: "Describe the test",
	reviewId: "review-3",
	state: "queued",
	onCancel: fn(),
};
export const Running = meta.story({
	args: {
		state: results({
			tests: [
				{ ...second, title: "Version 2 · Standard", reviewId: "review-2", state: "running" },
				second,
			],
		}),
	},
});
export const Cancelling = meta.story({
	args: { state: results({ tests: [finished(2, true), { ...second, cancelling: true }] }) },
});
export const Finished = meta.story({
	args: {
		state: results({
			tests: [
				{ ...finished(2, true), calls: <p>The workflow read the description.</p> },
				{ ...finished(3, false), calls: <p>The workflow read the comments.</p> },
			],
		}),
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("The author describes the test."));
		await expect(screen.getAllByRole("figure", { name: "description.md:4–5" })).toHaveLength(2);
		await expect(screen.getByText("The instructions leave out the browser.")).toBeVisible();
		await expect(screen.getByText("The workflow read the comments.")).toBeVisible();
		const excerpts = screen
			.getAllByRole("figure")
			.filter((figure) => figure.textContent.includes("Open the settings and press Tab."));
		await expect(excerpts).toHaveLength(2);
		for (const excerpt of excerpts) {
			await expect(excerpt).toHaveTextContent("Pull request · description.md:4–5");
		}
	},
});
export const StoppedAtBudget = meta.story({
	args: {
		state: results({
			tests: [
				finished(2, true),
				{
					...second,
					onCancel: undefined,
					state: "budget",
					reason: "The next model call would exceed the budget.",
				},
			],
		}),
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("Stopped at the budget"));
		await expect(screen.getByText("The author describes the test.")).toBeVisible();
	},
});
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { state: results() },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});
export const DarkMode = meta.story({ globals: { theme: "dark" }, args: { state: results() } });
