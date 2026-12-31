import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { PracticeItemTypeOption, ReviewOn } from "@/api/types.gen";
import { WorkOptionsContext } from "@/lib/work-options";
import { expectNoOverflowingElement } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { definitionOf } from "@/mocks/fixtures/practice";
import { expectUnavailable } from "@/test/controls";
import {
	mockDocumentItemType,
	mergeRequestOption,
	mockIssueItemType,
	mockPullRequestItemType,
	mockPullRequestReviewItemType,
	mockThreadItemType,
} from "./fixtures";

import { ReviewOnEditor } from "./ReviewOnEditor";

const meta = preview.meta({
	component: ReviewOnEditor,
	args: {
		itemType: mockPullRequestItemType,
		reviewOn: definitionOf().reviewOn,
		onChange: fn(),
	},
	parameters: { layout: "padded" },
	render: (args) => (
		<Stateful initial={args.reviewOn}>
			{(reviewOn, setReviewOn) => (
				<ReviewOnEditor
					{...args}
					reviewOn={reviewOn}
					onChange={(next) => {
						args.onChange(next);
						setReviewOn(next);
					}}
				/>
			)}
		</Stateful>
	),
});

export const GitLab = meta.story({
	decorators: [
		(Story) => (
			<WorkOptionsContext value={[mergeRequestOption]}>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ canvas, userEvent, args }) => {
		const closed = canvas.getByRole("checkbox", { name: "Closed without merging" });
		await userEvent.click(closed);
		await expect(closed).toBeChecked();
		await expect(args.onChange).toHaveBeenCalledWith({
			...args.reviewOn,
			events: [...args.reviewOn.events, "scm.pull_request.closed"].sort(),
		});
	},
});

export const PullRequest = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Starts")).toBeVisible();
		await expect(canvas.getByText("Along the way")).toBeVisible();
		await expect(canvas.getByText("Ends")).toBeVisible();
		await expect(canvas.getByRole("group", { name: "When" })).toBeVisible();
	},
});

export const PullRequestReview = meta.story({
	args: {
		itemType: mockPullRequestReviewItemType,
		reviewOn: { events: ["scm.pull_request_review.submitted"], state: {} },
	},
	play: async ({ canvas }) => {
		const strip = within(canvas.getByRole("group", { name: "Review on" }));
		await expect(
			strip.getByRole("checkbox", { name: "Pull request review submitted" }),
		).toBeChecked();
		await expect(strip.getAllByRole("checkbox")).toHaveLength(1);
		await expect(canvas.queryByRole("group", { name: "When" })).toBeNull();
	},
});

export const Conversation = meta.story({
	args: { itemType: mockThreadItemType, reviewOn: { events: ["chat.thread.settled"], state: {} } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Ends")).toBeNull();
	},
});

export const NoEventChosen = meta.story({
	args: { reviewOn: { events: [], state: {} } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"With no event chosen, this practice is reviewed only when someone requests a review.",
			),
		).toBeVisible();
	},
});

export const AnItemWithoutEvents = meta.story({
	args: { itemType: { ...mockDocumentItemType, events: [] }, reviewOn: { events: [], state: {} } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"This kind of work has no events. It is reviewed when someone requests a review.",
			),
		).toBeVisible();
	},
});

const ALL_ITEM_TYPES: { itemType: PracticeItemTypeOption; reviewOn: ReviewOn }[] = [
	{ itemType: mockPullRequestItemType, reviewOn: definitionOf().reviewOn },
	{ itemType: mockIssueItemType, reviewOn: { events: ["scm.issue.opened"], state: {} } },
	{ itemType: mockDocumentItemType, reviewOn: { events: ["docs.document.published"], state: {} } },
	{ itemType: mockThreadItemType, reviewOn: { events: ["chat.thread.settled"], state: {} } },
];

export const EveryItemType = meta.story({
	render: (args) => (
		<div className="space-y-8">
			{ALL_ITEM_TYPES.map(({ itemType, reviewOn }) => (
				<section key={itemType.kind} className="space-y-2">
					<h3 className="text-sm font-semibold">{itemType.label}</h3>
					<ReviewOnEditor {...args} itemType={itemType} reviewOn={reviewOn} />
				</section>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("group", { name: "Review on" })).toHaveLength(4);
	},
});

// Retain unsupported selected events so the author can remove them before saving.
export const AnEventTheItemTypeNoLongerOffers = meta.story({
	args: {
		reviewOn: { events: ["scm.pull_request.opened", "scm.pull_request.reviewed"], state: {} },
	},
	play: async ({ args, canvas, userEvent }) => {
		const stray = canvas.getByRole("checkbox", { name: "An event this version no longer offers" });
		await expect(stray).toBeChecked();

		await userEvent.click(stray);
		await expect(args.onChange).toHaveBeenCalledWith({
			events: ["scm.pull_request.opened"],
			state: {},
		});
		await expect(
			canvas.queryByRole("checkbox", { name: "An event this version no longer offers" }),
		).toBeNull();
	},
});

export const Invalid = meta.story({
	args: {
		reviewOn: { events: ["scm.pull_request.reviewed"], state: {} },
		eventsErrorId: "practice-review-settings-error",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Review on" })).toHaveAttribute(
			"data-invalid",
			"true",
		);
	},
});

export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas }) => {
		await expectUnavailable(canvas.getByRole("checkbox", { name: /^Opened/u }));
	},
});

export const TogglingEventsAndStates = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const strip = within(canvas.getByRole("group", { name: "Review on" }));
		await expect(strip.getByRole("checkbox", { name: /^Merged/u })).not.toBeChecked();

		await userEvent.click(strip.getByText("Merged"));
		await expect(strip.getByRole("checkbox", { name: /^Merged/u })).toBeChecked();
		await expect(args.onChange).toHaveBeenLastCalledWith({
			events: ["scm.pull_request.merged", "scm.pull_request.opened", "scm.pull_request.ready"],
			state: { draftStatus: ["NOT_DRAFT"] },
		});

		await userEvent.click(canvas.getByRole("checkbox", { name: "Draft" }));
		await expect(canvas.getByRole("checkbox", { name: "Draft" })).toBeChecked();
		await expect(args.onChange).toHaveBeenLastCalledWith(expect.objectContaining({ state: {} }));
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});
