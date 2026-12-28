import type { ReactNode } from "react";
import { expect, fn, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { withSettingsTab } from "@/stories/workspace-settings";

import { PracticeFeedbackModeSection } from "@/areas/practices/admin/practices/practice-feedback-mode/PracticeFeedbackModeSection";
import { WorkspaceDefaultUnset } from "@/areas/practices/admin/practices/practice-feedback-mode/PracticeFeedbackModeSection.stories";
import {
	FeedbackModeSkeleton,
	ReviewSettingsSkeleton,
} from "@/areas/practices/admin/practices/PracticeSkeletons";
import { WorkspacePracticeReviewBatch } from "@/areas/practices/admin/practices/WorkspacePracticeReviewBatch";
import { Empty as NoBatches } from "@/areas/practices/admin/practices/WorkspacePracticeReviewBatch.stories";
import { WorkspacePracticeReviewSchedule } from "@/areas/practices/admin/practices/WorkspacePracticeReviewSchedule";
import { Empty as NoSchedules } from "@/areas/practices/admin/practices/WorkspacePracticeReviewSchedule.stories";
import { WorkspacePracticeReviewSettings } from "@/areas/practices/admin/practices/WorkspacePracticeReviewSettings";
import { Configured } from "@/areas/practices/admin/practices/WorkspacePracticeReviewSettings.stories";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful, StatefulPatch } from "@/stories/stateful";

import { ReviewSettingsPage } from "./ReviewSettingsPage";

const configured = Configured.composed.args;
const feedbackMode = WorkspaceDefaultUnset.composed.args;

// The schedule has its own request. It stays available if the settings request fails.
function withSchedule(settings: ReactNode) {
	return (
		<div className="max-w-3xl space-y-8">
			{settings}
			<WorkspacePracticeReviewSchedule
				{...NoSchedules.composed.args}
				workspaceSlug={configured.workspaceSlug}
			/>
		</div>
	);
}

const sections = {
	"feedback-mode": (
		<Stateful initial={feedbackMode.overridesOnly}>
			{(overridesOnly, setOverridesOnly) => (
				<PracticeFeedbackModeSection
					{...feedbackMode}
					workspaceSlug={configured.workspaceSlug}
					overridesOnly={overridesOnly}
					onOverridesOnlyChange={setOverridesOnly}
				/>
			)}
		</Stateful>
	),
	"automated-review": withSchedule(<WorkspacePracticeReviewSettings {...configured} />),
	"past-work": (
		<div className="max-w-3xl">
			<WorkspacePracticeReviewBatch {...NoBatches.composed.args} />
		</div>
	),
};

const settingsFailure = (
	<QueryErrorAlert
		error={{ status: 503 }}
		title="We could not load the review settings"
		pending={false}
		onRetry={fn()}
	/>
);

const noModel = { status: "ready" } as const;
const unavailable = {
	readiness: { enabled: true, model: noModel },
	sections: {
		...sections,
		"automated-review": withSchedule(
			<WorkspacePracticeReviewSettings {...configured} model={noModel} />,
		),
	},
};

const meta = preview.meta({
	decorators: [withStandardPage],
	component: ReviewSettingsPage,
	parameters: { docs: isolatedDocs, layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	globals: { viewport: { value: "reflow" } },
	tags: ["page"],
	args: {
		section: "feedback-mode",
		workspaceSlug: configured.workspaceSlug,
		onSectionChange: fn(),
		readiness: {
			enabled: configured.workspace.enabled,
			model: configured.model,
		},
		sections,
	},
	render: (args) => (
		<StatefulPatch initial={{ section: args.section }}>
			{(view, patch) => (
				<ReviewSettingsPage
					{...args}
					section={view.section}
					onSectionChange={async (section) => {
						await args.onSectionChange(section);
						patch({ section });
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const FeedbackMode = meta.story({
	decorators: [withSettingsTab("review-settings", "acme")],
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("tab", { name: "Feedback mode" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(canvas.getByRole("heading", { name: "Workspace default" })).toBeVisible();
		await expectNoPageOverflow();
		const filter = within(canvas.getByRole("radiogroup", { name: "Filter practices" }));
		await userEvent.click(filter.getByRole("radio", { name: "Set by hand" }));
		await expect(canvas.getByText("Links the issue it closes")).toBeVisible();
		await userEvent.click(filter.getByRole("radio", { name: "All" }));
		await expect(filter.getByRole("radio", { name: "All" })).toBeChecked();
	},
});

export const AutomatedReview = meta.story({
	args: { section: "automated-review" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "How reviews start" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Keep checking new work" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const PastWork = meta.story({
	args: { section: "past-work" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Review past work" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const FeedbackModeLoading = meta.story({
	args: { sections: { ...sections, "feedback-mode": <FeedbackModeSkeleton /> } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("tabpanel")).toHaveTextContent("Loading feedback settings…");
	},
});

/**
 * Only a failed settings read replaces the whole tab: without it no control can show the workspace
 * default or whether sending is paused. A failed practice list keeps both.
 */
export const FeedbackModeSettingsLoadFailed = meta.story({
	args: {
		sections: {
			...sections,
			"feedback-mode": settingsFailure,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the review settings")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

export const AutomatedReviewLoading = meta.story({
	args: {
		section: "automated-review",
		sections: { ...sections, "automated-review": withSchedule(<ReviewSettingsSkeleton />) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("tabpanel")).toHaveTextContent("Loading review settings…");
	},
});

export const AutomatedReviewLoadFailed = meta.story({
	args: {
		section: "automated-review",
		sections: {
			...sections,
			"automated-review": withSchedule(settingsFailure),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the review settings")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Keep checking new work" })).toBeVisible();
	},
});

export const NoModelIsReady = meta.story({
	args: unavailable,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("note", { name: "Practice review readiness" })).toHaveTextContent(
			"No review model is ready",
		);
		await userEvent.click(canvas.getByRole("tab", { name: "Automated review" }));
		await expect(await canvas.findByText("No review model selected")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Choose a review model" })).toHaveAttribute(
			"href",
			"/w/acme/models?purpose=PRACTICE_REVIEW",
		);
	},
});

export const StateNotKnownYet = meta.story({
	args: { readiness: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByRole("note", { name: "Practice review readiness" }),
		).not.toBeInTheDocument();
		await expect(canvas.getByRole("tablist")).toBeVisible();
	},
});

export const SectionsAreRealTabs = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		const list = canvas.getByRole("tablist");
		await expect(list).toHaveAttribute("aria-orientation", "horizontal");
		await expect(
			within(list)
				.getAllByRole("tab")
				.map((tab) => tab.textContent),
		).toEqual(["Feedback mode", "Automated review", "Past work"]);
		await expect(canvas.getAllByRole("tabpanel")).toHaveLength(1);
		await expect(
			canvas.queryByRole("heading", { name: "How reviews start" }),
		).not.toBeInTheDocument();
		await expect(
			canvas.queryByRole("heading", { name: "Review past work" }),
		).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("tab", { name: "Automated review" }));
		await expect(args.onSectionChange).toHaveBeenCalledWith("automated-review");
		await expect(await canvas.findByRole("heading", { name: "How reviews start" })).toBeVisible();
		await waitFor(async () =>
			expect(canvas.queryByRole("heading", { name: "Workspace default" })).not.toBeInTheDocument(),
		);
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("tab", { name: "Past work", selected: true })).toHaveFocus();
		await expect(await canvas.findByRole("heading", { name: "Review past work" })).toBeVisible();
		await userEvent.keyboard("{Home}");
		await expect(canvas.getByRole("tab", { name: "Feedback mode", selected: true })).toHaveFocus();
		await expect(await canvas.findByRole("heading", { name: "Workspace default" })).toBeVisible();
	},
});

/**
 * Every tab sits inside the track, at every width: the active one does not stand out past the
 * track's edge, and a wrapped row grows the track instead of spilling over the section below.
 */
export const TabsSitInsideTheTrack = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		const track = canvas.getByRole("tablist").getBoundingClientRect();
		for (const tab of canvas.getAllByRole("tab")) {
			const box = tab.getBoundingClientRect();
			await expect(box.top).toBeGreaterThanOrEqual(track.top);
			await expect(box.bottom).toBeLessThanOrEqual(track.bottom);
		}
		await expect(canvas.getByRole("tabpanel").getBoundingClientRect().top).toBeGreaterThanOrEqual(
			track.bottom,
		);
	},
});
