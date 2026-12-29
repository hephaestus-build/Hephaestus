import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { reviewPracticeDefinition } from "@/stories/practice-level-parts";
import { expectNoPanelOverflow } from "@/stories/reflow";
import {
	expectSectionHeadings,
	expectSectionLines,
	expectSectionsFold,
} from "@/stories/section-lines";

import { removedPackage } from "@/components/practice-vocabulary/practice-package-fixtures";
import { practiceVersions, workspacePractices } from "./fixtures";
import { forgetLevelFolds } from "./level-folds";
import { PracticeLevel } from "./PracticeLevel";
import { SHEET_SECTIONS } from "./RecordSheet";
import { practiceLevel } from "./review-levels";

const [practice] = workspacePractices;
if (!practice) {
	throw new Error("The practice level needs a workspace practice.");
}
const retryPractice = fn();

const meta = preview.meta({
	component: PracticeLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	tags: ["drawer-level"],
	args: {
		workspaceSlug: "demo",
		path: { behind: [{ label: "Practice reviews", depth: 0 }], onClose: fn() },
		practice: {
			status: "ready",
			practice,
			definition: reviewPracticeDefinition(practice),
			groupName: "Review-ready work",
		},
		versions: { status: "ready", versions: practiceVersions },
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<InLevelStack entry={practiceLevel(practice.slug)} path={args.path}>
			{(level) => <PracticeLevel {...args} {...level} />}
		</InLevelStack>
	),
	// A fold is kept in this browser, so every story starts with all sections open.
	beforeEach: () => {
		forgetLevelFolds("practice");
		return () => forgetLevelFolds("practice");
	},
});

export const Default = meta.story({
	play: async ({ userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expect(
			panel.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent),
		).toEqual(
			expect.arrayContaining([SHEET_SECTIONS.what, SHEET_SECTIONS.state, SHEET_SECTIONS.technical]),
		);
		// One line between each two sections, one section size, and every section folds.
		await expectSectionLines(panelElement, 2);
		// The definition is the one Practice setup shows; its labels and folds step down under the
		// section, so only the sheet's title is an h2.
		await expectSectionHeadings(panelElement);
		await expect(panel.getAllByRole("heading", { level: 2 })).toHaveLength(1);
		panel.getByRole("heading", { level: 4, name: "What good looks like" });
		panel.getByRole("heading", { level: 4, name: "Review criteria" });
		await expectSectionsFold(panelElement, userEvent);
		// No counts: the Practices table's row has them.
		await expect(panel.queryByText(/^Counts/u)).toBeNull();
		await expect(panel.queryByText("Feedback delivered")).toBeNull();
		await expect(panelElement.querySelectorAll("[data-sheet-status]")).toHaveLength(1);
		await expect(panel.getByRole("link", { name: "Edit guide and details" })).toHaveAttribute(
			"href",
			expect.stringContaining("editGuide=true"),
		);
	},
});

/** One section folds by its heading button and opens again; header and title stay. */
export const FoldsASection = meta.story({
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		const button = panel.getByRole("button", { name: SHEET_SECTIONS.state });
		const content = document.getElementById(String(button.getAttribute("aria-controls")));
		await expect(button).toHaveAttribute("aria-expanded", "true");
		await expect(content).not.toHaveAttribute("hidden");
		await userEvent.click(button);
		await expect(button).toHaveAttribute("aria-expanded", "false");
		await expect(content).toHaveAttribute("hidden");
		await userEvent.click(button);
		await expect(button).toHaveAttribute("aria-expanded", "true");
		await expect(content).not.toHaveAttribute("hidden");
	},
});

/** Every version of the definition in its history: what changed, and when what it checks changed. */
export const Versions = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const history = within(panel.getByRole("list", { name: "History" }));
		history.getByText("Version 1");
		history.getByText("The first version of the definition.");
		history.getByText("Changed: Guidance.");
		history.getByText("Changed: Review criteria, Reads.");
		// Only the version that changed what a review checks says so.
		await expect(history.getAllByText(/What a review checks changed/u)).toHaveLength(1);
		panel.getByText("Current version");
	},
});

export const PackageHistory = meta.story({
	args: {
		versions: {
			status: "ready",
			versions: practiceVersions.map((version) =>
				version.number === 3
					? { ...version, changed: [], packageChanges: removedPackage }
					: version,
			),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const history = within(panel.getByRole("list", { name: "History" }));
		await expect(history.getByText("The workflow package changed.")).toBeVisible();
		await expect(history.getByText("prompts/check.md")).toBeVisible();
	},
});

/** A version that was read from a repository names the commit it was read at. */
export const VersionReadFromARepository = meta.story({
	args: {
		versions: {
			status: "ready",
			versions: practiceVersions.map((version) =>
				version.number === 3
					? { ...version, sourceCommit: "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39" }
					: version,
			),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const history = within(panel.getByRole("list", { name: "History" }));
		await expect(history.getByText("4f2a9c1")).toBeVisible();
		// No other version names a commit.
		await expect(history.getAllByText(/Read from a repository at commit/u)).toHaveLength(1);
	},
});

/** The versions could not be read: the definition still stands. */
export const VersionsFailed = meta.story({
	args: {
		versions: { status: "error", pending: false, error: new Error("Network down"), onRetry: fn() },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText(/the versions of this practice/u);
		panel.getByRole("heading", { name: SHEET_SECTIONS.what });
	},
});

/** A saved history fold does not hide a failed version read. */
export const FoldedVersionsFail = meta.story({
	play: async ({ args, mount, userEvent }) => {
		await mount();
		let panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: SHEET_SECTIONS.state }));
		await expect(panel.getByRole("button", { name: SHEET_SECTIONS.state })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
		const retry = fn();
		await mount(
			<InLevelStack entry={practiceLevel(practice.slug)} path={args.path}>
				{(level) => (
					<PracticeLevel
						{...args}
						{...level}
						versions={{
							status: "error",
							pending: false,
							error: new Error("Network down"),
							onRetry: retry,
						}}
					/>
				)}
			</InLevelStack>,
		);
		panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load the versions of this practice")).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeEnabled();
		await mount(
			<InLevelStack entry={practiceLevel(practice.slug)} path={args.path}>
				{(level) => <PracticeLevel {...args} {...level} />}
			</InLevelStack>,
		);
		panel = within(await settledDrawerPanel());
		const restored = panel.getByRole("button", { name: SHEET_SECTIONS.state });
		await expect(restored).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(restored);
		await expect(restored).toHaveAttribute("aria-expanded", "true");
	},
});

/** A practice the workspace no longer has says so. */
export const NoLongerInTheWorkspace = meta.story({
	args: {
		practice: { status: "missing" },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("This workspace no longer has this practice.");
	},
});

export const Loading = meta.story({
	args: { practice: { status: "loading" }, versions: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("heading", { name: SHEET_SECTIONS.what })).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		practice: {
			status: "error",
			pending: false,
			error: new Error("Network down"),
			onRetry: retryPractice,
		},
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Retry" }));
		await expect(retryPractice).toHaveBeenCalled();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});
