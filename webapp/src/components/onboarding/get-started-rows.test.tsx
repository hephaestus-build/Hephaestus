import { render } from "@testing-library/react";
import type { ReactNode } from "react";
import { assert, describe, expect, it } from "vitest";

import type {
	MemberReviewReadiness,
	PracticeProfileOverview,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import { firstRunContent } from "@/components/practice-profile/ProfileFirstRun";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import {
	LATEST_REVIEW,
	pullRequest,
	READY_REVIEW_READINESS,
} from "@/stories/practice-profile-story-mock-data";
import { minutesBefore } from "@/stories/story-clock";

import { reviewFromOverview } from "./get-started-open";
import { getStartedState } from "./get-started-rows";

const EXAMPLE = <a href="/example" />;

const LINKS = {
	setup: <a href="/setup" />,
	requestReview: <a href="/activity" />,
	example: EXAMPLE,
	conversation: <a href="/conversation" />,
};

/** The words of a row's summary, as a reader sees them. */
const words = (node: ReactNode) => render(<div>{node}</div>).container.textContent;

const RUNNING = {
	reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
	at: minutesBefore(1),
	item: pullRequest(12),
	status: "RUNNING" as const,
	progress: null,
};

type Overview = Pick<PracticeProfileOverview, "latestReview" | "activeReview" | "reviewReadiness">;

const overviewOf = (
	blocker: MemberReviewReadiness["blocker"],
	{ reviewed = false, running = false, latestStatus = "COMPLETE" } = {},
): Overview => ({
	latestReview: reviewed ? { ...LATEST_REVIEW, status: latestStatus } : null,
	activeReview: running ? RUNNING : null,
	reviewReadiness: { ...READY_REVIEW_READINESS, blocker },
});

/** Get started as the Practice profile builds it, from the onboarding read and the overview. */
function listFor(
	overview: Overview | undefined,
	onboarding: WorkspaceOnboarding = workspaceOnboarding(),
) {
	const state = getStartedState({
		workspaceName: "Acme",
		onboarding: { state: { status: "ready" }, data: onboarding },
		review:
			overview === undefined
				? undefined
				: {
						state: { status: "ready" },
						facts: reviewFromOverview(overview),
						// What the Practice profile passes: the first-run state's own words.
						content: firstRunContent(
							{
								workspaceName: "Acme",
								readiness: overview.reviewReadiness ?? READY_REVIEW_READINESS,
								activeReview: overview.activeReview ?? undefined,
								reviewed: false,
							},
							"GITHUB",
						),
					},
		links: LINKS,
	});
	if (state.status !== "ready") {
		throw new Error("Get started did not settle");
	}
	return state;
}

const reviewStatus = (overview: Overview, onboarding?: WorkspaceOnboarding) =>
	listFor(overview, onboarding).setup.find((row) => row.id === "first-review")?.status;

const GITLAB = {
	available: true,
	connectionId: 3,
	displayName: "GitLab",
	linked: false,
	providerType: "GITLAB",
	required: true,
};

/** The first-review row once the reader's latest review has the given status. */
const reviewRowAfter = (latestStatus: string) =>
	listFor(overviewOf(null, { reviewed: true, latestStatus })).setup.find(
		(each) => each.id === "first-review",
	);

describe("Get started's rows", () => {
	it("marks the first review done only once a review has recorded something", () => {
		expect(reviewStatus(overviewOf(null, { reviewed: true }))).toBe("done");
		expect(reviewStatus(overviewOf(null))).toBe("to-do");
		expect(reviewStatus(overviewOf(null, { running: true }))).toBe("in-progress");
	});

	it.each([
		"NO_AI",
		"REVIEWS_OFF",
		"NO_MODEL",
		"OUTSIDE_REVIEW_SCOPE",
		"WORKSPACE_INACTIVE",
	] as const)("leaves no review step for a decision the list cannot wait for: %s", (decided) => {
		expect(reviewStatus(overviewOf(decided))).toBeUndefined();
	});

	it("calls a review done only once it ended, and says how far it reached", () => {
		const row = reviewRowAfter;
		expect(row("COMPLETE")?.status).toBe("done");
		expect(words(row("COMPLETE")?.summary)).toMatch(/^Hephaestus has reviewed your work\./u);
		expect(row("PARTIAL")?.status).toBe("done");
		expect(words(row("PARTIAL")?.summary)).toMatch(/the part of your work that it reached/u);
		// A status this client does not know: the row claims only that the review exists.
		expect(words(row("SOMETHING_NEW")?.summary)).toBe(
			"Your latest review is beside the title of your Practice profile.",
		);
		// Still under way: a review that already recorded a result is left out of `activeReview`.
		expect(row("RUNNING")?.status).toBe("in-progress");
		expect(row("QUEUED")?.status).toBe("in-progress");
	});

	it.each(["FAILED", "CANCELLED"])(
		"keeps the step open after a %s review, and says that it did not finish",
		(latestStatus) => {
			const row = listFor(overviewOf(null, { reviewed: true, latestStatus })).setup.find(
				(each) => each.id === "first-review",
			);
			expect(row?.status).toBe("to-do");
			expect(words(row?.summary)).toMatch(/^Your latest review did not finish/u);
			expect(words(row?.summary)).not.toMatch(/has reviewed your work/u);
		},
	);

	it("keeps a review step for a review the reader can ask for", () => {
		expect(reviewStatus(overviewOf("ON_REQUEST_ONLY"))).toBe("to-do");
	});

	it("lets a review that waits for a step above it offer no second way on", () => {
		const { setup } = listFor(overviewOf("CHOICE_REQUIRED"), {
			...workspaceOnboarding(),
			aiChoiceRequired: true,
		});
		const review = setup.find((row) => row.id === "first-review");
		expect(review?.status).toBe("cannot-start");
		expect(review?.action).toBeUndefined();
		expect(setup.find((row) => row.id === "ai-choice")?.status).toBe("to-do");
	});

	it("shows one account step for each account the workspace requires and offers", () => {
		const { setup } = listFor(undefined, {
			...workspaceOnboarding(),
			links: [
				{ ...GITLAB, connectionId: 1, displayName: "GitHub", linked: true },
				{ ...GITLAB, connectionId: 2, displayName: "Slack", required: false },
				{ ...GITLAB, connectionId: 4, available: false },
			],
		});
		expect(setup.map((row) => [row.id, row.status])).toStrictEqual([["account:1", "done"]]);
	});

	it("offers the example only where practices are on, before Ask Hephaestus", () => {
		expect(listFor(overviewOf(null)).learn.map((row) => row.id)).toStrictEqual([
			"feedback-example",
			"conversation",
		]);
		expect(listFor(undefined).learn.map((row) => row.id)).toStrictEqual(["conversation"]);
	});

	it("offers Ask Hephaestus only where Hephaestus can answer", () => {
		const refused = listFor(undefined, {
			...workspaceOnboarding(),
			conversationRefusal: "UNAVAILABLE",
		});
		expect(refused.learn).toStrictEqual([]);
	});
});

describe("Get started's Continue", () => {
	it("leads to the first setup step the reader can take now, never to one that waits", () => {
		const { next } = listFor(overviewOf("CHOICE_REQUIRED"), {
			...workspaceOnboarding(),
			aiChoiceRequired: true,
		});
		expect(next?.about).toBe("Choose how AI handles your work");
		expect(next?.render).toBe(LINKS.setup);
	});

	it("leads to Activity for a review that runs only on request", () => {
		const { next } = listFor(overviewOf("ON_REQUEST_ONLY"));
		expect(next?.render).toBe(LINKS.requestReview);
	});

	it("offers the example while the first review waits for the reader's own work", () => {
		expect(listFor(overviewOf(null)).next).toStrictEqual({
			rowId: "feedback-example",
			about: "Follow an example of feedback",
			render: EXAMPLE,
		});
	});

	it("marks the example Done from this browser's record, apart from the setup count, and offers it no more", () => {
		const state = getStartedState({
			workspaceName: "Acme",
			onboarding: { state: { status: "ready" }, data: workspaceOnboarding() },
			review: {
				state: { status: "ready" },
				facts: reviewFromOverview(overviewOf(null)),
				content: firstRunContent(
					{ workspaceName: "Acme", readiness: READY_REVIEW_READINESS, reviewed: false },
					"GITHUB",
				),
			},
			exampleFollowed: true,
			links: LINKS,
		});
		assert(state.status === "ready");
		expect(state.learn.find((row) => row.id === "feedback-example")?.done).toBe(true);
		expect(state.setup.map((row) => row.status)).toStrictEqual(["to-do"]);
		expect(state.next).toBeUndefined();
	});

	it("offers nothing once setup is done", () => {
		expect(listFor(overviewOf(null, { reviewed: true })).next).toBeUndefined();
	});
});
