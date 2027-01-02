import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import type {
	Dispute,
	DisputeDecisionRequest,
	DisputeRequest,
	FollowedItemTrace,
	ReviewAnswers,
} from "@/api/types.gen";
import { ownItemTrace } from "@/mocks/fixtures/review-items";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { deferred } from "@/test/async";
import { cachedReadKey } from "@/test/cached-read-key";
import {
	loadRouteCode,
	renderRouteAt,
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
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", missing),
		// The steps of the review and its older results are not what this page is tested for.
		http.get("*/workspaces/acme/evaluation/traces/mine/:review", () =>
			review === undefined ? missing() : HttpResponse.json(review),
		),
		http.get("*/workspaces/acme/runs/*", missing),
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
											quoteErased: false,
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
	// The review of somebody else has no progress for this reader. Its answers are still there.
	expect(screen.queryByText("We could not find this review")).toBeNull();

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

const comparisonPath = `*/workspaces/acme/practices/reviews/${REVIEW}/comparison`;

it("opens what changed since the review before, above the answers", async () => {
	const user = reviewWithAnAnswer();
	server.use(
		http.get(comparisonPath, () =>
			HttpResponse.json({
				workflows: [
					{
						key: "review-comments",
						previous: {
							reviewId: "00000000-0000-4000-8000-000000000009",
							completedAt: "2026-11-28T10:00:00Z",
						},
						questions: [],
						findings: [
							{
								id: "00000000-0000-4000-8000-000000000008",
								kind: "NEGATIVE",
								statement: "No comment says what to change.",
								change: "RESOLVED",
							},
						],
					},
				],
			}),
		),
	);
	await user.click(
		await screen.findByRole("button", { name: /: 1 Finding resolved$/u }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText("No comment says what to change.");
});

it("keeps the answers when what changed could not be loaded, and says so", async () => {
	reviewWithAnAnswer();
	server.use(http.get(comparisonPath, () => HttpResponse.json({ status: 400 }, { status: 400 })));
	await screen.findByText("Fix this.", {}, ROUTE_RENDER_WAIT);
	screen.getByText("We could not load what changed since the review before");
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
	const form = within(await screen.findByRole("form", { name: /^Dispute:/u }));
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
		live: { status: "RUNNING", stopping: false, workflows: [], practices: [] },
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

it("says how a review stands when the person may see none of its runs", async () => {
	serveReview(undefined, {
		...ownItemTrace,
		review: { ...ownItemTrace.review, id: REVIEW },
		outcomes: [],
		runs: [],
	});
	renderRouteAt(path);

	await screen.findByRole("heading", { level: 2, name: /#1423/u }, ROUTE_RENDER_WAIT);
	await screen.findByText("Fix this.", {}, ROUTE_RENDER_WAIT);
});

it("says that there is no review when the reader can read neither its progress nor its answers", async () => {
	reviewWithAnAnswer(missing);
	await screen.findByText("We could not find this review", {}, ROUTE_RENDER_WAIT);
});

it("sends the right measurement of an admin, and shows the decision in place of the action", async () => {
	const dispute: Dispute = {
		id: "00000000-0000-4000-8000-000000000003",
		about: "ANSWER",
		reason: "Two of the four tests are new.",
		own: false,
		createdAt: new Date("2026-12-02T10:00:00Z"),
	};
	const saved = vi.fn<(decision: DisputeDecisionRequest) => void>();
	serveReview(() =>
		HttpResponse.json({
			criteria: [
				{
					key: "tested-changes",
					question: "How many changes have a test?",
					form: "MEASUREMENT",
					unit: "changes",
					options: [],
					complete: true,
					checks: [
						{
							id: "00000000-0000-4000-8000-000000000002",
							status: "ANSWERED",
							value: 1,
							total: 4,
							fromPerson: false,
							recordedAt: new Date("2026-12-01T10:00:00Z"),
							people: [],
							evidence: [],
							disputes: [dispute],
						},
					],
					notChecked: [],
				},
			],
			findings: [],
		} satisfies ReviewAnswers),
	);
	server.use(
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
		http.patch<{ dispute: string }, DisputeDecisionRequest>(
			"*/workspaces/acme/practices/reviews/disputes/:dispute",
			async ({ params, request }) => {
				const decision = await request.json();
				expect(params.dispute).toBe(dispute.id);
				saved(decision);
				Object.assign(dispute, {
					decision: decision.decision,
					decisionReason: decision.reason,
					decidedAt: new Date("2026-12-03T10:00:00Z"),
				});
				return new HttpResponse(null, { status: 204 });
			},
		),
	);
	renderRouteAt(path);
	const user = userEvent.setup();

	await user.click(await screen.findByRole("button", { name: "Decide" }, ROUTE_RENDER_WAIT));
	const form = within(await screen.findByRole("form", { name: /^Decide:/u }));
	await user.click(form.getByRole("radio", { name: "The reader is right: correct the answer" }));
	await user.click(form.getByRole("radio", { name: "Another value" }));
	await user.type(form.getByRole("textbox", { name: "changes" }), "2");
	await user.type(form.getByRole("textbox", { name: "Reason" }), "Both tests are in the diff.");
	// A value without its total is not an answer yet.
	expect(form.getByRole("button", { name: "Save decision" })).toHaveProperty("disabled", true);
	await user.type(form.getByRole("textbox", { name: "Out of" }), "4");
	await user.click(form.getByRole("button", { name: "Save decision" }));

	await screen.findByText("Both tests are in the diff.");
	expect(saved).toHaveBeenCalledExactlyOnceWith({
		decision: "CORRECTED",
		reason: "Both tests are in the diff.",
		answer: { status: "ANSWERED", value: 2, total: 4 },
		withdrawnFindings: [],
	});
	expect(screen.queryByRole("button", { name: "Decide" })).toBeNull();
});
