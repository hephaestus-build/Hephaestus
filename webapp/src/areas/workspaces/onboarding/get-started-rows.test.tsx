import { render } from "@testing-library/react";
import type { ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import { isVisibleReference, type ProviderReference } from "@/lib/item-reference";
import { exampleReference } from "@/stories/integrations/test-data";

import type {
	WorkSource,
	MemberReviewReadiness,
	PracticeProfileOverview,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import { firstReviewContent } from "@/integrations/items/first-review";
import type { LoadState } from "@/lib/panel-state";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import {
	LATEST_REVIEW,
	pullRequest,
	READY_REVIEW_READINESS,
} from "@/stories/practice-profile-story-mock-data";
import { minutesBefore } from "@/stories/story-clock";

import { reviewFromOverview } from "./get-started-open";
import { getStartedState } from "./get-started-rows";
import { getStartedDone, getStartedProgress } from "./GetStartedList";

const LINKS = {
	setup: <a href="/setup" />,
	example: <a href="/example" />,
	conversation: <a href="/conversation" />,
};

const ADMIN_LINKS = {
	...LINKS,
	adminSetup: <a href="/admin/settings" />,
	adminIntegration: (reference: ProviderReference) => (
		<a
			href={`/admin/integrations/${isVisibleReference(reference) ? reference.origin.provider : "onboarding"}`}
		/>
	),
};

/** The words of a row's summary, as a reader sees them. */
const words = (node: ReactNode) => render(<div>{node}</div>).container.textContent;

const RUNNING = {
	reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
	at: minutesBefore(1),
	item: pullRequest(12),
	status: "RUNNING" as const,
	feedbackAfterReview: null,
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
	{
		isAdmin = false,
		setupOpen,
		sources,
		setupState = { status: "ready" },
	}: {
		isAdmin?: boolean;
		setupOpen?: boolean;
		setupState?: LoadState;
		sources?: WorkSource[];
	} = {},
) {
	const state = getStartedState({
		workspaceName: "Acme",
		isAdmin,
		onboarding: { state: { status: "ready" }, data: onboarding },
		workspaceSetup: { state: setupState, open: setupOpen, sources },
		review:
			overview === undefined
				? undefined
				: {
						state: { status: "ready" },
						facts: reviewFromOverview(overview),
						// What the Practice profile passes: the first-run state's own words.
						content: firstReviewContent({
							workspaceName: "Acme",
							readiness: overview.reviewReadiness ?? READY_REVIEW_READINESS,
							activeReview: overview.activeReview ?? undefined,
							reviewed: false,
						}),
					},
		links: isAdmin ? ADMIN_LINKS : LINKS,
	});
	if (state.status !== "ready") {
		throw new Error("Get started did not settle");
	}
	return state;
}

const reviewStatus = (overview: Overview, onboarding?: WorkspaceOnboarding) =>
	listFor(overview, onboarding).setup.find((row) => row.id === "first-review")?.status;

/** A workspace where Hephaestus can answer under a Cloud choice. */
const withConversationModel = (): WorkspaceOnboarding => ({
	...workspaceOnboarding(),
	aiOptions: [{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: true, models: [] }],
});

const GITLAB = {
	available: true,
	connectionId: 3,
	displayName: "GitLab",
	linked: false,
	providerType: "GITLAB",
	reference: exampleReference({
		provider: "GITLAB",
		kind: "tool",
		id: "3",
		sourceKey: "3",
		title: "GitLab",
	}),
	required: true,
};

/** The first-review row once the reader's latest review has the given status. */
const reviewRowAfter = (latestStatus: string) =>
	listFor(overviewOf(null, { reviewed: true, latestStatus })).setup.find(
		(each) => each.id === "first-review",
	);

describe("Get started's rows", () => {
	it("shows the account's steps as done in a second workspace, and leaves only what is new there open", () => {
		const { setup } = listFor(overviewOf(null), {
			...withConversationModel(),
			aiChoice: "CLOUD",
			links: [{ ...GITLAB, linked: true }],
		});
		expect(setup.map((row) => [row.id, row.status])).toStrictEqual([
			["ai-choice", "done"],
			["account:3", "done"],
			["first-review", "to-do"],
		]);
	});

	it("marks the first review done only once a review has recorded something", () => {
		expect(reviewStatus(overviewOf(null, { reviewed: true }))).toBe("done");
		expect(reviewStatus(overviewOf(null))).toBe("to-do");
		expect(reviewStatus(overviewOf(null, { running: true }))).toBe("in-progress");
	});

	it.each([
		"NO_AI",
		"NO_IN_HOUSE_MODEL",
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
			"Your latest review is at the top of your Practices page.",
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
		const { setup } = listFor(overviewOf("NOT_ELIGIBLE"), {
			...workspaceOnboarding(),
			links: [GITLAB],
		});
		const review = setup.find((row) => row.id === "first-review");
		expect(review?.status).toBe("cannot-start");
		expect(review?.action).toBeUndefined();
		expect(setup.find((row) => row.id === "account:3")?.status).toBe("to-do");
	});

	it("asks for the AI choice where Hephaestus can answer, and never holds the review for it", () => {
		const unanswered = listFor(overviewOf(null), withConversationModel()).setup;
		expect(unanswered.map((row) => [row.id, row.status])).toStrictEqual([
			["ai-choice", "to-do"],
			["first-review", "to-do"],
		]);
		const [choice] = listFor(overviewOf(null), {
			...withConversationModel(),
			aiChoice: "CLOUD",
		}).setup;
		expect(choice?.status).toBe("done");
		expect(words(choice?.summary)).toBe("You chose Cloud.");
		// No model answers questions here, so there is nothing to choose for.
		expect(listFor(overviewOf(null)).setup.map((row) => row.id)).toStrictEqual(["first-review"]);
	});

	it.each(["NO_PRACTICE", "NO_MODEL"] as const)(
		"gives an admin a step to take for %s, which comes first",
		(gap) => {
			const list = listFor(overviewOf(gap), workspaceOnboarding(), { isAdmin: true });
			const review = list.setup.find((row) => row.id === "first-review");
			expect(review?.status).toBe("to-do");
			expect(list.next?.rowId).toBe("first-review");
			// A member meets no step that only an admin can take.
			expect(reviewStatus(overviewOf(gap))).toBeUndefined();
		},
	);

	it("gives an admin a step for a required integration that does not work, and a member none", () => {
		const onboarding = {
			...workspaceOnboarding(),
			links: [
				{
					...GITLAB,
					connectionId: 8,
					displayName: "Slack",
					providerType: "SLACK",
					reference: exampleReference({
						provider: "SLACK",
						kind: "tool",
						id: "8",
						sourceKey: "8",
						title: "Slack",
					}),
					available: false,
				},
				{
					...GITLAB,
					connectionId: 9,
					displayName: "Unavailable integration",
					providerType: "UNKNOWN",
					reference: { availability: "UNAVAILABLE" as const },
					available: false,
				},
			],
		};
		const admin = listFor(undefined, onboarding, { isAdmin: true }).setup;
		expect(admin.map(({ id, title, status }) => ({ id, title, status }))).toStrictEqual([
			{ id: "integration:8", title: "Reconnect Slack", status: "to-do" },
			{ id: "integration:9", title: "Fix a required integration", status: "to-do" },
		]);
		expect(admin[0]?.action?.props).toMatchObject({
			render: { props: { href: "/admin/integrations/SLACK" } },
		});
		expect(admin[1]?.action?.props).toMatchObject({
			render: { props: { href: "/admin/integrations/onboarding" } },
		});
		expect(listFor(undefined, onboarding).setup).toStrictEqual([]);
	});

	it.each([
		["GITHUB", true, true, "Syncing"],
		["GITLAB", false, true, "Reconnect GitLab"],
		["GITLAB", true, false, "Add a project to GitLab"],
		["OUTLINE", true, true, "Syncing"],
		["OUTLINE", true, false, "Select a collection"],
		["SLACK", true, false, "Choose a channel"],
	] as const)(
		"shows the setup gap for %s (usable %s, selected %s)",
		(provider, usable, selected, expected) => {
			const list = listFor(undefined, undefined, {
				isAdmin: true,
				setupOpen: true,
				sources: [
					{
						reference: exampleReference({
							provider,
							kind: "tool",
							id: "12",
							title: { GITHUB: "GitHub", GITLAB: "GitLab", OUTLINE: "Outline", SLACK: "Slack" }[
								provider
							],
						}),
						active: true,
						usable,
						selected,
						failed: !usable,
						ready: false,
					},
				],
			});
			expect(words(list.setup.find((each) => each.id === "workspace-setup")?.summary)).toContain(
				expected,
			);
		},
	);

	it("names every connection that needs attention, even on two servers with the same tool", () => {
		const list = listFor(undefined, undefined, {
			isAdmin: true,
			setupOpen: true,
			sources: ["docs.example.org", "design.example.org"].map((host, index) => ({
				reference: exampleReference({
					provider: "OUTLINE",
					kind: "tool",
					id: String(index + 1),
					host,
					title: "Outline",
				}),
				active: true,
				usable: true,
				selected: index === 0,
				ready: false,
				failed: false,
			})),
		});
		const setup = list.setup.find((row) => row.id === "workspace-setup");
		expect(setup?.status).toBe("to-do");
		const summary = words(setup?.summary);
		expect(summary).toMatch(/Syncing work from .*docs\.example\.org/u);
		expect(summary).toMatch(/Select a collection .*design\.example\.org/u);
	});
	it("gives an admin the workspace setup step while the server says setup is open, with words for the gap", () => {
		const withoutSource = listFor(overviewOf(null), undefined, {
			isAdmin: true,
			setupOpen: true,
		});
		const row = withoutSource.setup.find((each) => each.id === "workspace-setup");
		expect(row?.status).toBe("to-do");
		expect(words(row?.summary)).toMatch(/^Connect a source/u);
		// It comes before the first review, so it is the step to take.
		expect(withoutSource.setup.map((each) => each.id)).toStrictEqual([
			"workspace-setup",
			"first-review",
		]);
		expect(withoutSource.next?.rowId).toBe("workspace-setup");

		const withSource = listFor(overviewOf(null), undefined, {
			isAdmin: true,
			setupOpen: true,
			sources: [
				{
					reference: exampleReference({
						provider: "GITHUB",
						id: "7",
						kind: "tool",
						title: "GitHub",
					}),
					active: true,
					usable: true,
					selected: false,
					ready: false,
					failed: false,
				},
			],
		});
		expect(words(withSource.setup.find((each) => each.id === "workspace-setup")?.summary)).toMatch(
			/^Add a repository to GitHub, or include one in Review scope/u,
		);
	});

	it.each([
		{ reader: "an admin once setup is done", setupOpen: false, isAdmin: true },
		{ reader: "a member, who gets no fact", setupOpen: undefined, isAdmin: false },
	])("leaves out the workspace setup step for $reader", ({ setupOpen, isAdmin }) => {
		const list = listFor(overviewOf(null), undefined, { isAdmin, setupOpen });
		expect(list.setup.map((each) => each.id)).not.toContain("workspace-setup");
		expect(list.learn.map((each) => each.id)).not.toContain("workspace-setup");
	});

	it("keeps the other rows, with a retry and no claim that all is done, when the setup read fails", () => {
		const onRetry = vi.fn<() => void>();
		const list = listFor(overviewOf(null, { reviewed: true }), undefined, {
			isAdmin: true,
			// The last answer, from before the refresh failed.
			setupOpen: true,
			setupState: { status: "error", error: new Error("no answer"), pending: false, onRetry },
		});
		expect(list.setup.map(({ id, status }) => [id, status])).toStrictEqual([
			["first-review", "done"],
		]);
		expect(list.next).toBeUndefined();
		expect(list.learn).not.toHaveLength(0);
		expect(list.failure).toStrictEqual({ pending: false, onRetry });
		expect(getStartedDone(list)).toBe(false);
		expect(getStartedProgress(list)).toBeUndefined();
	});

	it("shows one account step for each account the workspace requires and offers", () => {
		const { setup } = listFor(undefined, {
			...workspaceOnboarding(),
			links: [
				{
					...GITLAB,
					connectionId: 1,
					displayName: "GitHub",
					providerType: "GITHUB",
					reference: exampleReference({
						provider: "GITHUB",
						kind: "tool",
						id: "1",
						title: "GitHub",
					}),
					linked: true,
				},
				{
					...GITLAB,
					connectionId: 2,
					displayName: "Slack",
					providerType: "SLACK",
					reference: exampleReference({ provider: "SLACK", kind: "tool", id: "2", title: "Slack" }),
					required: false,
				},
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

describe("the step to take first", () => {
	it("is the first setup step the reader can take now, never to one that waits", () => {
		const { next } = listFor(overviewOf("NOT_ELIGIBLE"), {
			...withConversationModel(),
			links: [GITLAB],
		});
		expect(next?.about).toBe("Choose which AI may answer your questions");
	});

	it("is the review where it runs only on request", () => {
		const { next } = listFor(overviewOf("ON_REQUEST_ONLY"));
		expect(next?.rowId).toBe("first-review");
	});

	it("is the example while the first review waits for the reader's own work", () => {
		expect(listFor(overviewOf(null)).next).toStrictEqual({
			rowId: "feedback-example",
			about: "Follow an example of feedback",
		});
	});

	it("is absent once setup is done", () => {
		expect(listFor(overviewOf(null, { reviewed: true })).next).toBeUndefined();
	});
});
