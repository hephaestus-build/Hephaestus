import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import {
	DISCUSSION,
	LATER_REVIEW_THREAD,
	REVIEW_THREAD,
	RUNNING_REVIEW_THREAD,
	UNAVAILABLE_REVIEW_THREAD,
} from "./fixtures";
import {
	type ProjectObservation,
	ProjectReviewPage,
	type ProjectReviewState,
	REVIEW_HEADING_ID,
} from "./ProjectReviewPage";
import { WithdrawTeamVersion } from "./WithdrawTeamVersion";

const OBSERVATIONS: ProjectObservation[] = [
	{
		id: "o1000000-0000-4000-8000-000000000001",
		practiceName: "Name the people the journey serves",
		summary: "The map names its persona but not the second user group from the brief.",
		withheld: false,
		notRead: "Hidden layers and images were not read.",
		problems: [
			{
				id: "p1000000-0000-4000-8000-000000000001",
				summary: "The caregiver from the brief has no lane.",
			},
		],
		// One place in one version, and one in another: the places of one observation need not share a version.
		citations: [
			{
				observationId: "o1000000-0000-4000-8000-000000000001",
				available: true,
				anchor: {
					versionId: "v1000000-0000-4000-8000-000000000002",
					versionSequence: 2,
					snapshotId: "s1000000-0000-4000-8000-000000000001",
					elementId: "e1000000-0000-4000-8000-000000000001",
					label: "Journey lanes",
				},
			},
			{
				observationId: "o1000000-0000-4000-8000-000000000001",
				available: true,
				anchor: {
					versionId: "v1000000-0000-4000-8000-000000000001",
					versionSequence: 1,
					snapshotId: "s1000000-0000-4000-8000-000000000002",
					elementId: "e1000000-0000-4000-8000-000000000001",
					label: "Journey lanes",
				},
			},
		],
	},
	{
		id: "o1000000-0000-4000-8000-000000000002",
		practiceName: "Back each pain point with evidence",
		summary: "Every pain point cites an interview note.",
		withheld: false,
		notRead: null,
		problems: [],
		citations: [
			{
				observationId: "o1000000-0000-4000-8000-000000000002",
				available: true,
				anchor: {
					versionId: "v1000000-0000-4000-8000-000000000002",
					versionSequence: 2,
					snapshotId: "s1000000-0000-4000-8000-000000000003",
					elementId: "e1000000-0000-4000-8000-000000000002",
					label: "Pain points",
				},
			},
		],
	},
	{
		id: "o1000000-0000-4000-8000-000000000003",
		practiceName: "Keep the journey map readable",
		summary: "The map has no places to cite.",
		withheld: false,
		notRead: null,
		problems: [],
		citations: [],
	},
];

const WITHOUT_SUMMARY = {
	id: "o1000000-0000-4000-8000-000000000005",
	practiceName: "Keep the journey map readable",
	summary: null,
	withheld: false,
	notRead: null,
	problems: [],
	citations: [],
};

const READY: ProjectReviewState = {
	status: "ready",
	review: LATER_REVIEW_THREAD,
	observations: { status: "ready", observations: OBSERVATIONS },
	discussion: { status: "ready", entries: DISCUSSION },
	coverageLink: <a href="#coverage" />,
	// Version 2 has an earlier review in the history, so the page compares the two.
	comparison: {
		status: "ready",
		kind: "changes",
		earlierReviewLink: <a href="#earlier" />,
		currentReviewLink: <a href="#current" />,
		partial: false,
		changes: [
			{
				id: "p1000000-0000-4000-8000-000000000001",
				practiceName: "Name the people the journey serves",
				summary: "The caregiver from the brief has no lane.",
				state: "NEW",
			},
			{
				id: "p1000000-0000-4000-8000-000000000009",
				practiceName: "Name the people the journey serves",
				summary: "The second persona has no name.",
				state: "ABSENT",
			},
		],
	},
};

const WITHDRAW = (
	<WithdrawTeamVersion versionNumber={2} onWithdraw={fn()} headingId={REVIEW_HEADING_ID} />
);

const meta = preview.meta({
	component: ProjectReviewPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		state: READY,
		reviews: { status: "ready", threads: [LATER_REVIEW_THREAD, REVIEW_THREAD] },
		anchorLink: ({ elementId }) => <a href={`#${elementId}`} />,
		reviewLink: (thread) => <a href={`#${thread.reviewId}`} />,
		teamLink: <a href="#team" />,
	},
});

/** The newest review shows its observations as text, with the other reviews beside it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" }),
		).toBeVisible();
		await expect(
			canvas.getByText("The caregiver from the brief has no lane.", { selector: "li li > span" }),
		).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "See what this review covered" }),
		).toHaveAttribute("href", "#coverage");
		await expect(canvas.queryByText(/\b(?:Met|Not met|Critical|Major)\b|agreed/u)).toBeNull();
	},
});

export const Discussion = meta.story({
	play: async ({ canvas }) => {
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(
			// Only the messages: a message's own citations and sources are lists too.
			[...discussion.querySelectorAll(":scope > div > [role=list] > [role=listitem]")].map(
				(item) => item.textContent,
			),
		).toStrictEqual([
			expect.stringContaining("The review found two needs"),
			expect.stringContaining("This message is hidden because something it rests on"),
		]);
		await expect(canvas.queryByRole("button", { name: /Record a decision/u })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /Ask Hephaestus/u })).toBeNull();
	},
});

/** The review has no discussion yet: no thread and no message, which is no error. */
export const DiscussionEmpty = meta.story({
	args: { state: { ...READY, discussion: { status: "ready", entries: [] } } },
	play: async ({ canvas }) => {
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(discussion).toHaveTextContent("No messages in this review.");
		await expect(within(discussion).queryByRole("listitem")).toBeNull();
	},
});

/** The review loaded, and its discussion is still loading. */
export const DiscussionLoading = meta.story({
	args: { state: { ...READY, discussion: { status: "loading" } } },
	play: async ({ canvas }) => {
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(within(discussion).queryByRole("listitem")).toBeNull();
		await expect(
			canvas.getByText("The caregiver from the brief has no lane.", { selector: "li li > span" }),
		).toBeVisible();
	},
});

/** The discussion failed to load: the observations stay. */
export const DiscussionError = meta.story({
	args: {
		state: {
			...READY,
			discussion: {
				status: "error",
				error: new globalThis.Error("Network error"),
				pending: false,
				onRetry: fn(),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The discussion could not load")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Observations" })).toBeVisible();
	},
});

export const WithheldObservation = meta.story({
	args: {
		state: {
			...READY,
			observations: {
				status: "ready",
				observations: [{ ...WITHOUT_SUMMARY, withheld: true }],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This observation is withheld because its sources may not be used here."),
		).toBeVisible();
	},
});

export const ObservationWithoutSummary = meta.story({
	args: {
		state: { ...READY, observations: { status: "ready", observations: [WITHOUT_SUMMARY] } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This observation has no summary.")).toBeVisible();
		await expect(canvas.queryByText(/withheld/u)).toBeNull();
	},
});

/** An observation names the places it cites, one for each version, and one with no places shows none. */
export const CitedPlaces = meta.story({
	play: async ({ canvas }) => {
		const observations = canvas.getByRole("region", { name: "Observations" });
		const groups = within(observations).getAllByRole("group", { name: "Cited in the work" });
		// Each label sits in its own <bdi>, so each place is read from its item, not matched as one text node.
		await expect(
			groups.map((group) =>
				within(group)
					.getAllByRole("listitem")
					.map((item) => item.textContent),
			),
		).toStrictEqual([
			["Journey lanes in version 2", "Journey lanes in version 1"],
			["Pain points in version 2"],
		]);
	},
});

/** A cited place that is no longer available says so, shows nothing of what it was, and opens nothing. */
export const CitedPlaceUnavailable = meta.story({
	args: {
		state: {
			...READY,
			observations: {
				status: "ready",
				observations: [
					{
						id: "o1000000-0000-4000-8000-000000000004",
						practiceName: "Back each pain point with evidence",
						summary: "Every pain point cites an interview note.",
						withheld: false,
						notRead: null,
						problems: [],
						citations: [
							{ observationId: "o1000000-0000-4000-8000-000000000004", available: false },
						],
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const observations = canvas.getByRole("region", { name: "Observations" });
		const places = within(observations).getByRole("group", { name: "Cited in the work" });
		await expect(places).toHaveTextContent("No longer available");
		await expect(within(places).queryByRole("link")).toBeNull();
	},
});

/** A review whose version is no longer available shows no observations and does not say why. */
export const VersionUnavailable = meta.story({
	args: {
		state: { ...READY, review: UNAVAILABLE_REVIEW_THREAD },
		reviews: { status: "ready", threads: [LATER_REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Version 1" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Observations" })).toBeNull();
		await expect(
			canvas.queryByRole("heading", { name: "What changed since the last review" }),
		).toBeNull();
	},
});

/** The work that the review read ended after the page loaded the review. */
export const EvidenceGone = meta.story({
	args: { state: { ...READY, observations: { status: "gone" } }, withdraw: WITHDRAW },
	play: async ({ canvas }) => {
		const observations = canvas.getByRole("region", { name: "Observations" });
		await expect(observations).toHaveTextContent("Evidence no longer available");
		await expect(canvas.queryByRole("button", { name: "Withdraw this version" })).toBeNull();
	},
});

export const Empty = meta.story({
	args: {
		state: {
			...READY,
			observations: { status: "ready", observations: [] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("There are no observations to show.")).toBeVisible();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { withdraw: WITHDRAW },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Project reviews" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" }, reviews: { status: "loading", rows: 3 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Project review" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to the team" })).toBeVisible();
	},
});

/** The review loaded, and its observations are still loading. The comparison loads on its own, so it shows its changes. */
export const SectionsLoading = meta.story({
	args: {
		state: { ...READY, observations: { status: "loading" } },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" }),
		).toBeVisible();
		const observations = canvas.getByRole("region", { name: "Observations" });
		await expect(within(observations).queryByRole("listitem")).toBeNull();
		await expect(observations).not.toHaveTextContent(/caregiver/u);
		const comparison = canvas.getByRole("region", { name: "What changed since the last review" });
		await expect(comparison).toHaveTextContent("The caregiver from the brief has no lane.");
	},
});

export const Error = meta.story({
	args: {
		state: {
			status: "error",
			error: new globalThis.Error("Network error"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review could not load")).toBeVisible();
	},
});

/** The review loaded, and one of its sections failed: the rest of the page stays. */
export const SectionError = meta.story({
	args: {
		state: {
			...READY,
			observations: {
				status: "error",
				error: new globalThis.Error("Network error"),
				pending: false,
				onRetry: fn(),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Observations could not load")).toBeVisible();
	},
});

/** A member can withdraw the version that the review read, for the whole team. */
export const WithWithdraw = meta.story({
	args: { withdraw: WITHDRAW },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Withdraw this version" })).toBeVisible();
	},
});

/** A version that has ended cannot be withdrawn again. The page claims no observations and no empty review. */
export const UnavailableHasNoWithdraw = meta.story({
	args: {
		state: { ...READY, review: UNAVAILABLE_REVIEW_THREAD },
		reviews: { status: "ready", threads: [LATER_REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD] },
		withdraw: WITHDRAW,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Withdraw this version" })).toBeNull();
		await expect(
			canvas.getByText(/Evidence no longer available\. The observations/u),
		).toBeVisible();
		await expect(canvas.queryByText("There are no observations to show.")).toBeNull();
	},
});

export const Running = meta.story({
	args: {
		state: { ...READY, review: RUNNING_REVIEW_THREAD },
		reviews: { status: "ready", threads: [RUNNING_REVIEW_THREAD, REVIEW_THREAD] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The review is running.")).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Observations" })).not.toBeInTheDocument();
	},
});
export const Waiting = meta.story({
	args: {
		state: { ...READY, review: { ...RUNNING_REVIEW_THREAD, status: "QUEUED", live: undefined } },
	},
});
/** The connection or the server fails, and the page keeps what it read last. */
export const NotUpdating = meta.story({
	args: { stale: true, state: { ...READY, review: RUNNING_REVIEW_THREAD } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Reviews are not updating/u)).toBeVisible();
		await expect(canvas.getByText("The review is running.")).toBeVisible();
	},
});
export const Stopping = meta.story({
	args: {
		state: {
			...READY,
			review: {
				...RUNNING_REVIEW_THREAD,
				live: { status: "RUNNING", stopping: true, practices: [] },
			},
		},
	},
});

export const EndedWithoutObservations = meta.story({
	args: {
		state: { ...READY, review: { contentState: "ENDED", reviewId: "ended", versionNumber: 3 } },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The review ended. There are no observations to show."),
		).toBeVisible();
	},
});
export const AllPracticesHidden = meta.story({
	args: {
		state: {
			...READY,
			observations: { status: "ready", observations: [] },
			comparison: { status: "ready", kind: "unavailable" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("There are no observations to show.")).toBeVisible();
	},
});
export const RunningWithoutContent = meta.story({
	args: {
		state: {
			...READY,
			review: {
				...RUNNING_REVIEW_THREAD,
				itemTitle: undefined,
				live: { status: "RUNNING", stopping: false, practices: [] },
			},
		},
		reviews: { status: "ready", threads: [] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The review is running.")).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Observations" })).toBeNull();
	},
});
