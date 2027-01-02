import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import type {
	Dispute,
	DisputeRequest,
	FollowedItemTrace,
	LearningOutcome,
	LinkedLearningEntry,
	ProfileReviewDetail,
} from "@/api/types.gen";
import { ownItemTrace } from "@/mocks/fixtures/review-items";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { openProfileReviewDetail } from "@/stories/profile-reviews-story-mock-data";
import { deferred } from "@/test/async";
import { cachedReadKey } from "@/test/cached-read-key";
import {
	loadRouteCode,
	renderRouteAt,
	renderRouteAtWithRouter,
	ROUTE_RENDER_WAIT,
	testQueryClient,
} from "@/test/router-harness";

const REVIEW = "00000000-0000-4000-8000-000000000001";
const path = `/w/acme/reviews/${REVIEW}`;

beforeAll(async () => loadRouteCode(path), ROUTE_RENDER_WAIT.timeout);

const missing = () => HttpResponse.json({ status: 404 }, { status: 404 });

/** The server of a review with one answer. It keeps what a reader says against it. */
function serveReview(
	answers: () => Response | undefined | Promise<Response> = () => undefined,
	review?: FollowedItemTrace,
) {
	const disputes: Dispute[] = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/acme/conversation", missing),
		// The steps of the review and its older results are not what this page is tested for.
		http.get("*/workspaces/acme/evaluation/traces/mine/:review", () =>
			review === undefined ? missing() : HttpResponse.json(review),
		),
		http.get("*/workspaces/acme/my-reviews/:review/runs/*", missing),
		http.get("*/workspaces/acme/practice-profile/reviews/:review", missing),
		http.get("*/workspaces/acme/learning/outcomes", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practices/reviews/:review/answers", async () => {
			const refused = await answers();
			return (
				refused ??
				HttpResponse.json({
					criteria: [
						{
							key: "comment-clarity",
							question: "Does the comment say what to change and why?",
							subjectType: "comment",
							expectation: "The comment names a change or a problem.",
							form: "RUBRIC",
							options: [
								{
									key: "unclear",
									label: "Unclear",
									description: "Neither is there.",
									interpretation: "NOT_MET",
								},
							],
							complete: true,
							checks: [
								{
									id: "00000000-0000-4000-8000-000000000002",
									partType: "comment",
									status: "ANSWERED",
									optionKey: "unclear",
									fromPerson: false,
									recordedAt: "2026-12-01T10:00:00Z",
									people: [],
									evidence: [
										{
											kind: "LOCATION",
											ofReviewedWork: true,
											partType: "comment",
											open: true,
											quote: "Fix this.",
										},
									],
									disputes,
								},
							],
							notChecked: [],
						},
					],
					findings: [],
				})
			);
		}),
		http.post<never, DisputeRequest>(
			"*/workspaces/acme/practices/reviews/disputes",
			async ({ request }) => {
				const { about, reason } = await request.json();
				disputes.push({
					id: "00000000-0000-4000-8000-000000000003",
					about,
					reason,
					own: true,
					createdAt: new Date("2026-12-02T10:00:00Z"),
				});
				return new HttpResponse(null, { status: 201 });
			},
		),
		http.delete("*/workspaces/acme/practices/reviews/disputes/:dispute", ({ params }) => {
			disputes.splice(
				disputes.findIndex(({ id }) => id === params.dispute),
				1,
			);
			return new HttpResponse(null, { status: 204 });
		}),
	);
}

function reviewWithAnAnswer(
	answers?: Parameters<typeof serveReview>[0],
	client = testQueryClient(),
	review?: FollowedItemTrace,
) {
	serveReview(answers, review);
	renderRouteAt(path, client);
	return userEvent.setup();
}

it("shows the answer with its quote, and a dispute until the reader takes it back", async () => {
	const user = reviewWithAnAnswer();
	await screen.findByText("Fix this.", {}, ROUTE_RENDER_WAIT);

	await user.click(screen.getByRole("button", { name: "Dispute" }));
	const form = within(await screen.findByRole("form", { name: /^Dispute:/u }));
	await user.type(form.getByRole("textbox", { name: "Why?" }), "It names the line.");
	await user.click(form.getByRole("button", { name: "Dispute" }));

	await screen.findByText("It names the line.");
	// The reader is a member. Only an admin decides.
	expect(screen.queryByRole("button", { name: "Decide" })).toBeNull();

	await user.click(screen.getByRole("button", { name: "Take back" }));
	await screen.findByRole("button", { name: "Dispute" });
	expect(screen.queryByText("It names the line.")).toBeNull();
});

it("says that the answers could not be loaded, and never that there are none", async () => {
	reviewWithAnAnswer(() => HttpResponse.json({ status: 400 }, { status: 400 }));
	await screen.findByText("We could not load the answers of this review", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("This review recorded no Check.")).toBeNull();
});

it("shows no quote from an earlier visit when the server then refuses the reader", async () => {
	// As in the app: a read counts as fresh for 30 seconds, and the cache keeps an answer for minutes.
	const client = testQueryClient({ staleTime: QUERY_STALE_TIME_MS });
	const later = deferred<Response>();
	const answers = vi
		.fn<() => Response | undefined | Promise<Response>>()
		.mockReturnValueOnce(undefined)
		.mockReturnValueOnce(later.promise);
	reviewWithAnAnswer(answers, client);
	await screen.findByText("Fix this.", {}, ROUTE_RENDER_WAIT);

	// The reader leaves and comes back at once. Meanwhile they lost access to the work.
	cleanup();
	renderRouteAt(path, client);
	await waitFor(() => expect(answers).toHaveBeenCalledTimes(2), ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Fix this.")).toBeNull();
	later.resolve(missing());
	await waitFor(() => expect(client.isFetching()).toBe(0));
	expect(screen.queryByText("Fix this.")).toBeNull();
	expect(screen.queryByText("We could not load the answers of this review")).toBeNull();
});

it("reads the answers again when a write is refused, because the answer can have changed", async () => {
	const answers = vi.fn<() => undefined>();
	const user = reviewWithAnAnswer(answers);
	server.use(
		http.post(
			"*/workspaces/acme/practices/reviews/disputes",
			() => HttpResponse.json({ status: 409 }, { status: 409 }),
			{ once: true },
		),
	);
	await screen.findByText("Fix this.", {}, ROUTE_RENDER_WAIT);
	expect(answers).toHaveBeenCalledOnce();

	await user.click(screen.getByRole("button", { name: "Dispute" }));
	const form = within(screen.getByRole("form", { name: /^Dispute:/u }));
	await user.type(form.getByRole("textbox", { name: "Why?" }), "It names the line.");
	await user.click(form.getByRole("button", { name: "Dispute" }));

	await waitFor(() => expect(answers).toHaveBeenCalledTimes(2));
	// The reason is still in its field for the next try.
	expect(form.getByRole("textbox", { name: "Why?" })).toHaveProperty("value", "It names the line.");
});

it("reads the answers again when the review ends", async () => {
	const running: FollowedItemTrace = {
		...ownItemTrace,
		review: { ...ownItemTrace.review, id: REVIEW, status: "RUNNING" },
		live: { status: "RUNNING", stopping: false, practices: [] },
		outcomes: [],
		runs: [
			{
				run: "run-1",
				kind: "review",
				reviewId: REVIEW,
				state: "running",
				queuedAt: new Date("2026-12-01T10:00:00Z"),
				lastProgressAt: new Date("2026-12-01T10:00:00Z"),
			},
		],
	};
	const client = testQueryClient();
	const answers = vi.fn<() => undefined>();
	reviewWithAnAnswer(answers, client, running);
	await screen.findByText("Fix this.", {}, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(client.isFetching()).toBe(0));
	const before = answers.mock.calls.length;

	act(() => {
		client.setQueriesData(
			{
				queryKey: cachedReadKey("getMyEvaluationTrace", {
					workspaceSlug: "acme",
					reviewId: REVIEW,
				}),
			},
			{
				...running,
				live: { ...running.live, status: "COMPLETE" },
				runs: running.runs.map((run) => ({ ...run, state: "finished" })),
			},
		);
	});
	await waitFor(() => expect(answers).toHaveBeenCalledTimes(before + 1));
});

it("names the competency of a practice, and opens the practice in Learning", async () => {
	serveReview();
	const practice: LinkedLearningEntry = {
		key: "migration-safety",
		kind: "RESOURCE",
		type: "PRACTICE",
		name: "Migration safety",
		summary: "A migration can be undone.",
		state: "ACTIVE",
		minutes: null,
		source: "PAGE",
	};
	const outcome = {
		key: "undo-a-migration",
		name: "Undo a migration",
		type: "LEARNING_OUTCOME",
		summary: "Take a migration back without loss.",
		icon: null,
		color: null,
		helpsWith: [],
		helpedBy: [practice],
	} satisfies LearningOutcome;
	server.use(
		http.get("*/workspaces/acme/practice-profile/reviews/:review", () =>
			HttpResponse.json({
				...openProfileReviewDetail,
				review: { ...openProfileReviewDetail.review, id: REVIEW },
			} satisfies ProfileReviewDetail),
		),
		http.get("*/workspaces/acme/learning/outcomes", () =>
			HttpResponse.json([
				// A learning outcome also lists the practice, and is no group.
				outcome,
				{ ...outcome, key: "safe-changes", name: "Safe changes", type: "COMPETENCY" },
			] satisfies LearningOutcome[]),
		),
		http.get("*/workspaces/acme/learning/entries/migration-safety", missing),
	);
	const { router } = renderRouteAtWithRouter(path);
	await screen.findByRole("rowheader", { name: "Safe changes" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("rowheader", { name: "Undo a migration" })).toBeNull();

	await userEvent.click(screen.getByRole("button", { name: "Migration safety" }));
	await waitFor(() => expect(router.state.status).toBe("idle"), ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe("/w/acme/learning/resources/migration-safety");
});
