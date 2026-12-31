import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { FeedbackAfterReview } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";

import { ROW_LINK_CLASS, RowLinkArrow } from "@/areas/reviews/vocabulary/PracticeTable";
import { DetailDrawerHeader } from "@/components/patterns/details/drawer/DetailDrawerHeader";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { DrawerBody, DrawerTitle } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { withPageBehind } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { groups } from "@/stories/practice-profile-story-mock-data";
import {
	openProfileReviewDetail,
	reviewsLevel,
	tracedMergeRequest,
} from "@/stories/profile-reviews-story-mock-data";
import { expectNoPanelOverflow } from "@/stories/reflow";

import { type ProfileReviewDetailState, ProfileReviewLevel } from "./ProfileReviewLevel";

const detail = openProfileReviewDetail;
const { review } = detail;

const loaded = { status: "ready", detail } satisfies ProfileReviewDetailState;

const [, focused] = detail.results;
if (!focused) {
	throw new Error("The review carries a second result");
}

const readyWith = (fields: Partial<typeof detail>): ProfileReviewDetailState => ({
	status: "ready",
	detail: { ...detail, ...fields },
});

const practiceTable = () => screen.getByRole("table", { name: "Every practice in this review" });

/** Every state belongs to the review at depth one, after that drawer has entered. */
async function settledReviewPanel() {
	const panel = await waitFor(() => {
		const level = document.querySelector<HTMLElement>(
			'[data-slot="drawer-content"][data-detail-depth="1"]',
		);
		if (level === null) {
			throw new Error("The review drawer has not opened.");
		}
		return level;
	});
	await expectSettledVisible(panel);
	return panel;
}

/** Always stacked on the reviews list, so every story mounts it as a drawer's second level. */
const withReviewPage: typeof withPageBehind = (Story, context) =>
	context.name === "Standalone" ? <Story /> : withPageBehind(Story, context);
const meta = preview.meta({
	component: ProfileReviewLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withReviewPage],
	args: {
		path: {
			behind: [
				{ label: "Practices", depth: 0 },
				{ label: "Reviews of your work", depth: 1 },
			],
			onClose: fn(),
		},
		state: loaded,
		positionOnWork: 2,
		totalOnWork: 2,
		groupOf: () => groups[0],
		onOpenPractice: fn(),
		observationLink: (result) => (
			<InlineLink
				className={ROW_LINK_CLASS}
				aria-label={`Open observation for ${result.practiceName}`}
				render={
					<DetailStackLink
						entry={{ kind: "practice", id: result.practiceSlug }}
						levelSearch={{ practiceTab: "results", observation: result.id }}
					/>
				}
			>
				Open observation
				<RowLinkArrow />
			</InlineLink>
		),
		filters: {},
		onFiltersChange: fn(),
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<DetailDrawerStack stack={[reviewsLevel, { kind: "review", id: review.id }]} onClose={fn()}>
			{(entry, level) =>
				entry.kind === "review" ? (
					<ProfileReviewLevel {...args} nested={level.nested} />
				) : (
					// A covered level is not inert, so it is a dialog with a name like any other.
					<>
						<DetailDrawerHeader
							nested={level.nested}
							path={{ behind: args.path?.behind.slice(0, 1) ?? [], onClose: level.closeTo }}
							current="Reviews of your work"
						>
							<DrawerTitle>Reviews of your work</DrawerTitle>
						</DetailDrawerHeader>
						<DrawerBody />
					</>
				)
			}
		</DetailDrawerStack>
	),
	tags: ["drawer-level"],
});

export const Default = meta.story({
	play: async ({ args }) => {
		const panel = await settledReviewPanel();
		// The work line is the link to the original; asking for another review is the list's.
		await expect(screen.getByRole("link", { name: /!1423/u })).toHaveAttribute(
			"href",
			tracedMergeRequest.reference.url ?? "",
		);
		await expect(screen.queryByRole("link", { name: /^Open the original/u })).toBeNull();
		await expect(screen.queryByRole("button", { name: /Request review/u })).toBeNull();
		within(panel).getByRole("separator");
		await expect(screen.getByText("Requested")).toBeVisible();
		await expect(screen.getByText("Review 2 of 2")).toBeVisible();
		// The review lists its practices and nothing else: no tabs.
		await expect(screen.queryByRole("tablist")).toBeNull();

		// The feedback this review gave sits with its observations in their practices, not here.
		await expect(screen.queryByText("Feedback from this review")).toBeNull();
		await expect(screen.queryByRole("list", { name: "Your feedback" })).toBeNull();

		const table = within(practiceTable());
		for (const result of detail.results) {
			await expect(table.getByRole("button", { name: result.practiceName })).toBeVisible();
		}
		await userEvent.click(table.getByRole("button", { name: "Thin controllers" }));
		await expect(args.onOpenPractice).toHaveBeenCalledWith("thin-controllers");
		await expectNoPanelOverflow(panel);
	},
});

export const ExactObservationLinks = meta.story({
	play: async () => {
		await settledReviewPanel();
		const table = within(practiceTable());
		const link = table.getByRole("link", { name: `Open observation for ${focused.practiceName}` });
		await expect(link).toHaveAttribute("href", expect.stringContaining(focused.id));
		await expect(table.queryByRole("button", { name: /^Show evidence/u })).toBeNull();
	},
});

export const NothingRecorded = meta.story({
	args: { state: readyWith({ results: [], feedback: [] }) },
	play: async () => {
		await settledReviewPanel();
		await expect(
			screen.getByText("This review recorded no observations about your work."),
		).toBeVisible();
		await expect(screen.queryByRole("list", { name: "Your feedback" })).toBeNull();
	},
});

/** A review that failed says so first, and what is missing from it does not read like its result. */
export const Failed = meta.story({
	args: {
		state: readyWith({
			review: {
				...review,
				status: "FAILED",
				feedbackAfterReview: { work: "NO_FEEDBACK", personal: "NO_FEEDBACK" },
			},
			results: [],
			feedback: [],
		}),
	},
	play: async () => {
		const panel = within(await settledReviewPanel());
		await expect(panel.getByText(/^The review stopped before it finished\./u)).toBeVisible();
		await expect(panel.getByText("There is no observation to show.")).toBeVisible();
		await expect(panel.queryByText(/no comment on the work|no personal feedback/u)).toBeNull();
		await expect(panel.queryByText(/recorded no observations/u)).toBeNull();
	},
});

export const RunningWithNothingRecorded = meta.story({
	args: {
		state: readyWith({
			review: { ...review, status: "RUNNING", completedAt: undefined },
			results: [],
			feedback: [],
		}),
	},
	play: async () => {
		const panel = within(await settledReviewPanel());
		await expect(panel.getByText("Created")).toBeVisible();
		await expect(panel.queryByText("Reviewed")).toBeNull();
		await expect(screen.getByText("Running")).toBeVisible();
		await expect(
			screen.getByText("Observations appear here as the review reaches each practice."),
		).toBeVisible();
		await expect(screen.queryByText(/recorded no observation/u)).toBeNull();
	},
});

/**
 * A partial review may have run to the end with a practice failed or withheld, and this view has no
 * stop reason to say which, so its status claims neither. The results it recorded still list.
 */
export const PartialReview = meta.story({
	args: { state: readyWith({ review: { ...review, status: "PARTIAL" } }) },
	play: async () => {
		const panel = within(await settledReviewPanel());
		await expect(panel.getByRole("button", { name: "Partial" })).toHaveAccessibleDescription(
			"The review’s observations cover only the work it reached.",
		);
		await expect(panel.queryByText(/did not finish|stopped before/iu)).toBeNull();
		await expect(
			within(practiceTable()).getByRole("button", { name: focused.practiceName }),
		).toBeVisible();
	},
});

/** A review a schedule started says so in its header, as a requested one does. */
export const ScheduledReview = meta.story({
	args: { state: readyWith({ review: { ...review, origin: "SCHEDULE" } }) },
	play: async () => {
		const panel = within(await settledReviewPanel());
		await expect(panel.getByText("Scheduled")).toBeVisible();
		await expect(panel.queryByText("Requested")).toBeNull();
	},
});

/** As GitHub heads a pull request: the title, then its number, muted, as the link to the original. */
export const TitleWithNumber = meta.story({
	args: {
		state: readyWith({
			review: {
				...review,
				item: {
					...review.item,
					reference: exampleReference({
						id: "19",
						kind: "scm.pull_request",
						provider: "GITHUB",
						nativeLabel: "#19",
						title: "Add rate limiting",
						url: "https://github.com/acme/api/pull/19",
					}),
				},
			},
		}),
	},
	play: async () => {
		await settledReviewPanel();
		const heading = screen.getByRole("heading", {
			name: /Add rate limiting #19.*GitHub/u,
		});
		await expect(
			within(heading).getByRole("link", { name: /opens in a new tab/u }),
		).toHaveTextContent("#19");
	},
});

/** A GitLab merge request keeps the provider's own sign, "!", in its number. */
export const MergeRequestNumber = meta.story({
	args: {
		state: readyWith({
			review: {
				...review,
				item: {
					...review.item,
					reference: { ...tracedMergeRequest.reference, title: "Add rate limiting" },
				},
			},
		}),
	},
	play: async () => {
		await settledReviewPanel();
		await expect(
			screen.getByRole("heading", {
				name: /Add rate limiting !1423.*GitLab/u,
			}),
		).toBeVisible();
	},
});

export const UntitledItem = meta.story({
	args: { state: readyWith({ review: { ...review, item: tracedMergeRequest } }) },
	play: async () => {
		await settledReviewPanel();
		await expect(screen.getByRole("heading", { name: /^!1423.*GitLab/u })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async () => {
		await settledReviewPanel();
		await expect(practiceTable()).toHaveAttribute("aria-busy", "true");
	},
});

/** A server fault is worth repeating, so the level offers Retry and calls it once per press. */
export const LoadFailed = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 503 }, onRetry: fn() } },
	play: async ({ args }) => {
		await settledReviewPanel();
		await expect(screen.getByText("We could not load this review")).toBeVisible();
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		if (args.state.status !== "error") {
			throw new Error("This story renders the error state.");
		}
		await expect(args.state.onRetry).toHaveBeenCalledTimes(1);
	},
});

/** A review that is not the reader's, or is gone, answers 404, which offers no retry. */
export const NotFound = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 404 }, onRetry: fn() } },
	play: async () => {
		await settledReviewPanel();
		await expect(screen.getByText("We could not find this review")).toBeVisible();
		await expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledReviewPanel());
	},
});

/** Work without a provider number still links to its original URL through its title. */
export const DocumentLink = meta.story({
	args: {
		state: readyWith({
			review: {
				...review,
				item: {
					...review.item,
					kind: "docs.document",
					reference: exampleReference({
						id: "architecture",
						kind: "docs.document",
						provider: "OUTLINE",
						title: "Architecture notes",
						url: "https://example.com/documents/architecture",
					}),
				},
			},
		}),
	},
	play: async () => {
		const panel = within(await settledReviewPanel());
		const title = panel.getByRole("heading", { name: /^Architecture notes/u });
		await expect(within(title).getByRole("link", { name: /^Architecture notes/u })).toHaveAttribute(
			"href",
			"https://example.com/documents/architecture",
		);
	},
});

const withFeedback = (feedbackAfterReview: FeedbackAfterReview) => ({
	state: readyWith({
		review: {
			...review,
			status: feedbackAfterReview.work === "REVIEW_NOT_FINISHED" ? "FAILED" : "COMPLETE",
			feedbackAfterReview,
		},
	}),
});

export const PersonalFeedbackNotWritten = meta.story({
	args: withFeedback({ work: "FEEDBACK", personal: "NOT_WRITTEN" }),
	play: async () => {
		const panel = await settledReviewPanel();
		await expect(panel).toHaveTextContent("Complete, feedback not written");
		await expect(panel).toHaveTextContent("Hephaestus posted feedback on the work.");
		await expect(panel).toHaveTextContent("Hephaestus could not write your personal feedback.");
		await expectNoPanelOverflow(panel);
	},
});

export const PersonalFeedbackReady = meta.story({
	args: withFeedback({ work: "NO_FEEDBACK", personal: "FEEDBACK" }),
});

export const StillWriting = meta.story({
	args: withFeedback({ work: "PENDING", personal: "PENDING" }),
});

export const NoFeedback = meta.story({
	args: withFeedback({ work: "NO_FEEDBACK", personal: "NO_FEEDBACK" }),
});

export const CommentNotWritten = meta.story({
	args: withFeedback({ work: "NOT_WRITTEN", personal: "FEEDBACK" }),
});

export const ReviewNotFinished = meta.story({
	args: withFeedback({ work: "REVIEW_NOT_FINISHED", personal: "REVIEW_NOT_FINISHED" }),
});

export const NewerReview = meta.story({
	args: withFeedback({ work: "NEWER_REVIEW", personal: "NEWER_REVIEW" }),
});

export const WorkChanged = meta.story({
	args: withFeedback({ work: "WORK_CHANGED", personal: "WORK_CHANGED" }),
});

export const ObservationsOnly = meta.story({
	args: withFeedback({ work: "OBSERVATIONS_ONLY", personal: "OBSERVATIONS_ONLY" }),
});

export const OnlyOnWork = meta.story({
	args: withFeedback({ work: "FEEDBACK", personal: "WORK_ONLY" }),
});

export const OnlyPersonal = meta.story({
	args: withFeedback({ work: "PERSON_ONLY", personal: "FEEDBACK" }),
});

export const NothingToSay = meta.story({
	args: withFeedback({ work: "NO_FEEDBACK", personal: "NOTHING_TO_SAY" }),
});

export const FeedbackOff = meta.story({
	args: withFeedback({ work: "NO_FEEDBACK", personal: "NOT_ENABLED" }),
});

export const NoLinkedAuthor = meta.story({
	args: withFeedback({ work: "NO_FEEDBACK", personal: "NO_LINKED_AUTHOR" }),
});

export const PersonNotEligible = meta.story({
	args: withFeedback({ work: "NO_FEEDBACK", personal: "PERSON_NOT_ELIGIBLE" }),
});

export const Standalone = meta.story({
	render: (args) => (
		<div className="mx-auto max-w-3xl">
			<ProfileReviewLevel {...args} path={undefined} observationLink={undefined} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("dialog")).toBeNull();
		await expect(canvas.getByRole("table")).toBeVisible();
	},
});
