import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/common/InlineLink";
import { DetailDrawerHeader } from "@/components/layout/detail-drawer/DetailDrawerHeader";
import { DetailDrawerStack } from "@/components/layout/detail-drawer/DetailDrawerStack";
import { DetailStackLink } from "@/components/layout/detail-drawer/DetailStackLink";
import { ROW_LINK_CLASS, RowLinkArrow } from "@/components/practice-vocabulary/PracticeTable";
import { DrawerBody, DrawerTitle } from "@/components/ui/drawer";
import { withPageBehind } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { groups } from "@/stories/practice-profile-story-mock-data";
import { openProfileReviewDetail } from "@/stories/profile-reviews-story-mock-data";
import { expectNoPanelOverflow } from "@/stories/reflow";

import {
	practiceLevel,
	reviewLevel,
	REVIEWS_LEVEL,
	REVIEWS_OF_YOUR_WORK,
} from "./practice-profile-search";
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
const meta = preview.meta({
	component: ProfileReviewLevel,
	parameters: { layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: {
			behind: [
				{ label: "Practice profile", depth: 0 },
				{ label: REVIEWS_OF_YOUR_WORK, depth: 1 },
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
						entry={practiceLevel(result.practiceSlug)}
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
		<DetailDrawerStack stack={[REVIEWS_LEVEL, reviewLevel(review.id)]} onClose={fn()}>
			{(entry, level) =>
				entry.kind === "review" ? (
					<ProfileReviewLevel {...args} nested={level.nested} />
				) : (
					// A covered level is not inert, so it is a dialog with a name like any other.
					<>
						<DetailDrawerHeader nested={level.nested}>
							<DrawerTitle>{REVIEWS_OF_YOUR_WORK}</DrawerTitle>
						</DetailDrawerHeader>
						<DrawerBody />
					</>
				)
			}
		</DetailDrawerStack>
	),
	tags: ["autodocs"],
});

export const Default = meta.story({
	play: async ({ args }) => {
		const panel = await settledReviewPanel();
		// The work line is the link to the original; asking for another review is the list's.
		await expect(
			screen.getByRole("link", { name: new RegExp(review.item.label, "u") }),
		).toHaveAttribute("href", review.item.url ?? "");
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
			screen.getByText(
				"This review recorded no observation about you, so there is nothing to list here.",
			),
		).toBeVisible();
		await expect(screen.queryByRole("list", { name: "Your feedback" })).toBeNull();
	},
});

/** A requested review that kept what it lists: the observations are the earlier review's, and it says so. */
export const ObservationsKept = meta.story({
	args: {
		state: readyWith({
			results: detail.results.map((result) => ({ ...result, reviewId: "earlier-review" })),
		}),
	},
	play: async () => {
		const panel = within(await settledReviewPanel());
		await expect(panel.getByText("Kept from the last review")).toBeVisible();
		await expect(panel.getByText(/did not review them again/u)).toBeVisible();
	},
});

/** A reused observation beside a new one: the review did look at the work, so it claims no such thing. */
export const SomeObservationsKept = meta.story({
	args: {
		state: readyWith({
			results: detail.results.map((result, index) =>
				index === 0 ? { ...result, reviewId: "earlier-review" } : result,
			),
		}),
	},
	play: async () => {
		const panel = within(await settledReviewPanel());
		// The review's own observation is listed, so the review did look at the work.
		await expect(practiceTable()).toBeVisible();
		await expect(panel.queryByText("Kept from the last review")).toBeNull();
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
				item: { ...review.item, provider: "GITHUB", label: "#19", title: "Add rate limiting" },
			},
		}),
	},
	play: async () => {
		await settledReviewPanel();
		const heading = screen.getByRole("heading", {
			name: "Add rate limiting, pull request #19",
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
			review: { ...review, item: { ...review.item, title: "Add rate limiting" } },
		}),
	},
	play: async () => {
		await settledReviewPanel();
		await expect(
			screen.getByRole("heading", {
				name: `Add rate limiting, merge request ${review.item.label}`,
			}),
		).toBeVisible();
	},
});

export const UntitledItem = meta.story({
	args: { state: readyWith({ review: { ...review, item: { ...review.item, title: undefined } } }) },
	play: async () => {
		await settledReviewPanel();
		await expect(
			screen.getByRole("heading", { name: new RegExp(`^Merge request ${review.item.label}`, "u") }),
		).toBeVisible();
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
					provider: "OUTLINE",
					label: "Architecture notes",
					title: "Architecture notes",
					url: "https://example.com/documents/architecture",
					container: undefined,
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
