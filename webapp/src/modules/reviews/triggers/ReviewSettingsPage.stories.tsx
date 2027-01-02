import type { ReactNode } from "react";
import { expect, fn, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { ReviewSettingsSkeleton } from "./ReviewSettingsSkeleton";
import { WorkspacePracticeReviewBatch } from "./WorkspacePracticeReviewBatch";
import { Empty as NoBatches } from "./WorkspacePracticeReviewBatch.stories";
import { WorkspacePracticeReviewSchedule } from "./WorkspacePracticeReviewSchedule";
import { Empty as NoSchedules } from "./WorkspacePracticeReviewSchedule.stories";
import { WorkspacePracticeReviewSettings } from "./WorkspacePracticeReviewSettings";
import { Configured } from "./WorkspacePracticeReviewSettings.stories";

import { ReviewSettingsPage } from "./ReviewSettingsPage";

const configured = Configured.composed.args;

// The schedule has its own request. It stays available if the settings request fails.
function withSchedule(settings: ReactNode) {
	return (
		<div className="max-w-3xl space-y-8">
			{settings}
			<WorkspacePracticeReviewSchedule {...NoSchedules.composed.args} />
		</div>
	);
}

const sections = {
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
		section: "automated-review",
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

export const AutomatedReview = meta.story({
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

export const AutomatedReviewLoading = meta.story({
	args: {
		sections: { ...sections, "automated-review": withSchedule(<ReviewSettingsSkeleton />) },
	},
	play: async ({ canvas }) => {
		await expect(
			await within(canvas.getByRole("tabpanel")).findByText("Loading review settings…"),
		).toHaveAttribute("role", "status");
	},
});

export const AutomatedReviewLoadFailed = meta.story({
	args: {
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
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("note", { name: "Practice review readiness" })).toHaveTextContent(
			"No review model is ready",
		);
		await expect(canvas.getByText("No review model selected")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Choose a review model" })).toHaveAttribute(
			"href",
			"/w/acme/admin/models?purpose=PRACTICE_REVIEW",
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
		await expect(
			within(list)
				.getAllByRole("tab")
				.map((tab) => tab.textContent),
		).toEqual(["Automated review", "Past work"]);
		await expect(canvas.getAllByRole("tabpanel")).toHaveLength(1);
		await expect(
			canvas.queryByRole("heading", { name: "Review past work" }),
		).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("tab", { name: "Past work" }));
		await expect(args.onSectionChange).toHaveBeenCalledWith("past-work");
		await expect(await canvas.findByRole("heading", { name: "Review past work" })).toBeVisible();
		await waitFor(async () =>
			expect(canvas.queryByRole("heading", { name: "How reviews start" })).not.toBeInTheDocument(),
		);
		await userEvent.keyboard("{Home}");
		await expect(
			canvas.getByRole("tab", { name: "Automated review", selected: true }),
		).toHaveFocus();
		await expect(await canvas.findByRole("heading", { name: "How reviews start" })).toBeVisible();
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
