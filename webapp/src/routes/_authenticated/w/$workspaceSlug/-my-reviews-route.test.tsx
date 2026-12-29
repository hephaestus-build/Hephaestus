import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, beforeEach, expect, it, onTestFinished } from "vitest";

import type { EvidenceCitation, ReviewTraceResult } from "@/api/types.gen";
import {
	reviewAccounts,
	reviewFeedback,
	resultDetail,
	reviewDetailCompleted,
	reviewTraceOf,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import type { Call } from "@/areas/reviews/admin/practice-reviews/review-call-types";
import { reviewStep } from "@/areas/reviews/admin/practice-reviews/review-step-fixtures";
import { metOwnResult, ownItemTrace } from "@/areas/reviews/practice-trace/fixtures";
import { problemType } from "@/lib/problem-detail";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { installPasskeyChallenge } from "@/runtime/auth/passkey-challenge";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const { review, item } = ownItemTrace;
const list = "/w/acme/work/reviews";
const detail = `/w/acme/reviews/${review.id}`;
const api = "*/workspaces/acme";

beforeAll(async () => loadRouteCode(list, detail, "/verify-passkey"), ROUTE_RENDER_WAIT.timeout);
beforeEach(() => {
	server.use(
		http.get("*/api/user/home/activity", () => HttpResponse.json({ hasNew: false })),
		http.get(`${api}/practices/items/${item.id}`, () =>
			HttpResponse.json({
				item,
				reviews: { content: [], page: 0, size: 1, totalElements: 0, totalPages: 0 },
			}),
		),
		http.get(`${api}/practices/items/${item.id}/trace`, () =>
			HttpResponse.json({ item, events: [], practices: [], reviews: [review] }),
		),
		http.get(`${api}/practices/reviews/lineage`, () =>
			HttpResponse.json({ status: 404 }, { status: 404 }),
		),
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("MEMBER"))),
		...accountHandlers,
		...workspaceHandlers(),
	);
});

function servesOwnReview() {
	server.use(
		http.get(`${api}/my-reviews`, () =>
			HttpResponse.json({
				content: [
					{
						reviewId: review.id,
						itemId: item.id,
						label: item.label,
						createdAt: review.createdAt,
						status: review.status,
					},
				],
			}),
		),
		http.get(`${api}/practices/results/${metOwnResult.id}`, () =>
			HttpResponse.json({
				...metOwnResult,
				explanation: "The reviewer can follow the checks in the description.",
				practiceVersionNumber: 1,
				feedback: [],
				evidence: null,
			}),
		),
		http.get(`${api}/my-reviews/${review.id}`, () =>
			HttpResponse.json({
				...ownItemTrace,
				results: [metOwnResult],
				live: { practices: [], stopping: false, status: "COMPLETE" },
			}),
		),
	);
}

it("opens a review of your work from the list on its own address", async () => {
	servesOwnReview();
	const { router } = renderRouteAtWithRouter(list);
	const row = await screen.findByRole("link", { name: item.label }, ROUTE_RENDER_WAIT);
	await userEvent.click(row);
	await screen.findByText(metOwnResult.practiceName, undefined, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe(detail);
});

it("keeps an admin on their own review and follows the previous review across a page boundary", async () => {
	servesOwnReview();
	let staffReads = 0;
	const earlier = {
		...review,
		id: "98000000-0000-4000-8000-000000000001",
		createdAt: new Date(review.createdAt.getTime() - 60_000),
	};
	const fetched: number[] = [];
	server.use(
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get(`${api}/practices/reviews/${review.id}`, () => {
			staffReads += 1;
			return HttpResponse.json(reviewDetailCompleted);
		}),
		http.get(`${api}/practices/items/${item.id}`, ({ request }) => {
			const page = Number(new URL(request.url).searchParams.get("page"));
			fetched.push(page);
			return HttpResponse.json({
				item,
				reviews: {
					content: [
						{
							review: [review, earlier][page],
							results: [],
							feedback: [],
							positionOnWork: 2 - page,
							totalOnWork: 2,
						},
					],
					page,
					size: 1,
					totalPages: 2,
					totalElements: 2,
				},
			});
		}),
	);
	const { router } = renderRouteAtWithRouter(list);
	await userEvent.click(await screen.findByRole("link", { name: item.label }, ROUTE_RENDER_WAIT));
	await screen.findByText(metOwnResult.practiceName, undefined, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: /^Changes\b/u }));
	await screen.findByText("Previous review", undefined, ROUTE_RENDER_WAIT);
	expect(fetched).toContain(1);
	expect(router.state.location.search).toMatchObject({ view: "changes" });
	router.history.back();
	await waitFor(() =>
		expect(screen.getByRole("button", { name: /^Changes\b/u }).getAttribute("aria-expanded")).toBe(
			"false",
		),
	);
	expect(staffReads).toBe(0);
});

it("shows the owner their recorded steps without opening private contents through staff reads", async () => {
	servesOwnReview();
	let staffReads = 0;
	server.use(
		http.get(`${api}/my-reviews/${review.id}/steps`, ({ request }) => {
			expect(new URL(request.url).searchParams.get("itemId")).toBe(item.id);
			return HttpResponse.json({
				reviewId: review.id,
				contentState: "SHOWN",
				steps: [
					reviewStep("workflow[0].agent", {
						id: "d7c78c21-f96e-4e48-96a8-07a67b530df1",
						label: "Check the change",
						contents: "UNAVAILABLE",
					}),
				],
			});
		}),
		http.get(`${api}/practices/reviews/${review.id}/:part`, () => {
			staffReads += 1;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
	);
	renderRouteAtWithRouter(detail);
	await userEvent.click(
		await screen.findByRole("button", { name: /^Workflow\b/u }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText("Check the change", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: "Inspect Check the change" })).toBeNull();
	expect(staffReads).toBe(0);
});

it("keeps an admin's own review visible when staff reads require a passkey", async () => {
	servesOwnReview();
	let refusals = 0;
	server.use(
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get(`${api}/practices/reviews/${review.id}`, () => {
			refusals += 1;
			return HttpResponse.json(
				{ status: 403, type: problemType("passkey-required") },
				{ status: 403 },
			);
		}),
	);
	const { router } = renderRouteAtWithRouter(detail);
	onTestFinished(installPasskeyChallenge(router));
	await screen.findByText(metOwnResult.practiceName, undefined, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(refusals).toBe(1), ROUTE_RENDER_WAIT);
	await screen.findByRole("region", { name: "Admin tools" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe(detail);
});

it("shows an admin personal review status without opening the result or agent reads", async () => {
	let reads = 0;
	server.use(
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("OWNER"))),
		http.get(`${api}/my-reviews/${review.id}`, () =>
			HttpResponse.json({ status: 404 }, { status: 404 }),
		),
		http.get(`${api}/practices/reviews/${review.id}`, () =>
			HttpResponse.json({
				...reviewDetailCompleted,
				id: review.id,
				item,
				status: "COMPLETE",
				audience: "PERSONAL",
				origin: "REQUEST",
				requestedBy: reviewAccounts.grace,
				feedbackAfterReview: null,
				results: null,
				runtime: null,
				usage: null,
			}),
		),
		http.get(`${api}/practices/reviews/${review.id}/:part`, () => {
			reads += 1;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
	);
	renderRouteAtWithRouter(detail);
	await screen.findByText("Only the person can read the results.", undefined, ROUTE_RENDER_WAIT);
	screen.getByText("Requested by Grace Hopper");
	expect(screen.queryByText(metOwnResult.practiceName)).toBeNull();
	await userEvent.click(screen.getByRole("button", { name: /^Workflow\b/u }));
	await screen.findByText("The workflow log is unavailable to you.");
	await userEvent.click(screen.getByRole("button", { name: /^Feedback\b/u }));
	await screen.findByText("Feedback is unavailable to you.");
	await userEvent.click(screen.getByRole("button", { name: /^Changes\b/u }));
	await screen.findByRole("link", { name: "Open the work and its history" });
	expect(reads).toBe(0);
});

it("keeps an instance admin outside the workspace off own and technical reads", async () => {
	let ownReads = 0;
	let technicalReads = 0;
	server.use(
		http.get("*/user", () => HttpResponse.json(currentUser)),
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get(`${api}/members/me`, () => HttpResponse.json({ status: 404 }, { status: 404 })),
		http.get(`${api}/my-reviews/${review.id}`, () => {
			ownReads += 1;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
		http.get(`${api}/practices/reviews/${review.id}`, () =>
			HttpResponse.json({
				...reviewDetailCompleted,
				audience: "PERSONAL",
			}),
		),
		http.get(`${api}/practices/reviews/${review.id}/:part`, () => {
			technicalReads += 1;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
	);
	renderRouteAtWithRouter(detail);
	await screen.findByText("Only the person can read the results.", undefined, ROUTE_RENDER_WAIT);
	expect(ownReads).toBe(0);
	expect(technicalReads).toBe(0);
});

it("reads an operational agent's answer when an admin opens its trace entry", async () => {
	const operational = { ...reviewDetailCompleted, id: review.id, item };
	const step = reviewStep("workflow[0].agent", {
		id: "d7c78c21-f96e-4e48-96a8-07a67b530df1",
		kind: "AGENT",
		label: "Find the test command",
		contents: "STORED",
	});
	let answerReads = 0;
	server.use(
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get(`${api}/practices/reviews/${review.id}`, () => HttpResponse.json(operational)),
		http.get(`${api}/practices/reviews/${review.id}/coverage`, () =>
			HttpResponse.json({ contentState: "UNAVAILABLE", fileCount: null }),
		),
		http.get(`${api}/practices/reviews/lineage`, () =>
			HttpResponse.json({ status: 404 }, { status: 404 }),
		),
		http.get(`${api}/practices/reviews/${review.id}/trace`, () =>
			HttpResponse.json(reviewTraceOf(operational)),
		),
		http.get(`${api}/practices/reviews/${review.id}/steps`, () =>
			HttpResponse.json({ reviewId: review.id, contentState: "SHOWN", steps: [step] }),
		),
		http.get(`${api}/practices/reviews/${review.id}/steps/${step.id}`, () => {
			answerReads += 1;
			return HttpResponse.json({
				step,
				error: null,
				loopKey: "README.md",
				output: "The README names the command.",
			});
		}),
	);
	const { router } = renderRouteAtWithRouter(detail);
	await userEvent.click(
		await screen.findByRole("button", { name: /^Workflow\b/u }, ROUTE_RENDER_WAIT),
	);
	await userEvent.click(
		await screen.findByRole("button", { name: "Workflow log" }, ROUTE_RENDER_WAIT),
	);
	const open = await screen.findByRole(
		"button",
		{ name: "Inspect Find the test command" },
		ROUTE_RENDER_WAIT,
	);
	expect(answerReads).toBe(0);
	await userEvent.click(open);
	await screen.findByText(/The README names the command/u, undefined, ROUTE_RENDER_WAIT);
	expect(answerReads).toBe(1);
	expect(router.state.location.search).toMatchObject({
		view: "workflow",
		step: step.id,
		workflowTab: "step",
	});
});

it("checks later feedback pages before calling a result undelivered", async () => {
	const operational = { ...reviewDetailCompleted, id: review.id, item, feedbackAfterReview: null };
	const trace = reviewTraceOf(reviewDetailCompleted);
	const entry = trace.content?.results.shown[0];
	const [first, last] = reviewFeedback.filter((row) => row.destination === "ON_WORK");
	assert(entry);
	assert(first);
	assert(last);
	assert(trace.content);
	const content = {
		...trace.content,
		results: { total: 1, shown: [entry] },
		feedback: {
			loaded: true,
			onPracticePage: [],
			onWork: [
				{
					id: last.id,
					resultIds: [entry.id],
					state: "DELIVERED",
					textHidden: false,
					text: "The second page covers this result.",
					deliveredAt: last.createdAt,
					comments: [],
				},
			],
		},
	};
	server.use(
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get(`${api}/practices/reviews/${review.id}`, () => HttpResponse.json(operational)),
		http.get(`${api}/practices/reviews/${review.id}/trace`, () =>
			HttpResponse.json({ ...trace, content }),
		),
		http.get(`${api}/practices/reviews/${review.id}/coverage`, () =>
			HttpResponse.json({ contentState: "UNAVAILABLE", fileCount: null }),
		),
		http.get(`${api}/practices/reviews/${review.id}/steps`, () =>
			HttpResponse.json({ reviewId: review.id, contentState: "SHOWN", steps: [] }),
		),
		http.get(`${api}/practices/reviews/feedback`, ({ request }) => {
			const page = Number(new URL(request.url).searchParams.get("page"));
			return HttpResponse.json({
				page,
				size: 1,
				totalPages: 2,
				totalElements: 2,
				content: [first, { ...last, state: "DELIVERED", textHidden: false }].slice(page, page + 1),
			});
		}),
	);
	renderRouteAtWithRouter(`${detail}?view=feedback`);
	await screen.findByText("The second page covers this result.", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("region", { name: "Results without feedback on the work" })).toBeNull();
});

it("moves Evidence with Places and compares the previous review", async () => {
	const operational = {
		...reviewDetailCompleted,
		id: review.id,
		item,
		status: "PARTIAL" as const,
		stopReason: "TIMED_OUT",
		createdAt: new Date("2026-01-03T10:00:00Z"),
		feedbackAfterReview: { work: "PERSON_ONLY" },
	};
	const [practice, second] = operational.practices;
	assert(practice, "The review needs a practice with a result.");
	assert(second, "The review needs a practice without a result.");
	const earlier = {
		...review,
		id: "234f22a9-b5a3-4f4b-8bde-3ef6446027cf",
		createdAt: new Date("2026-01-02T10:00:00Z"),
	};
	const citations = ["src/queue.ts", "src/worker.ts"].map((path): EvidenceCitation => ({
		path,
		startLine: 14,
		endLine: 14,
		sourceKind: "scm.pull-request.diff",
		quote: "return queued;",
		side: "NEW",
		commit: null,
		sourcePath: null,
		verification: null,
	}));
	const answer = resultDetail();
	const entry: ReviewTraceResult = {
		id: answer.id,
		evidenceHidden: false,
		item,
		outcome: "NOT_MET",
		places: citations,
		practiceSlug: practice.practiceSlug,
		problems: [],
		recordedAt: operational.createdAt,
		severity: null,
		summary: "The queue stops too early.",
	};
	const trace = reviewTraceOf(operational);
	const before = { ...entry, id: "234f22a9-b5a3-4f4b-8bde-3ef6446027aa", outcome: "MET" as const };
	const peer = {
		...entry,
		id: "234f22a9-b5a3-4f4b-8bde-3ef6446027ab",
		outcome: "MET" as const,
		places: [],
	};
	const call = {
		id: "queue-timeout",
		kind: "AGENT",
		status: "SUCCEEDED",
		label: "Check how the queue stops",
		askedAt: "2026-01-03T10:00:00Z",
		asked: { prompt: "Check what the queue does on timeout.", parts: [] },
		answer: "A timeout stops the queue.",
	} satisfies Call;
	const quote = {
		id: "queue-line",
		path: "src/queue.ts",
		line: 14,
		endLine: 14,
		change: "added",
		source: "scm.pull-request.diff",
		quote: "return queued;",
		call: call.id,
	};
	const caseContext = {
		results: {
			[entry.id]: { person: "alex", evidence: [quote] },
			[peer.id]: { person: "priya" },
			[before.id]: { person: "alex" },
			"234f22a9-b5a3-4f4b-8bde-3ef6446027ac": {
				person: "alex",
				evidence: [{ ...quote, path: "src/hidden.ts" }],
			},
		},
		people: { alex: "Alex Rivera", priya: "Priya Nair" },
		practiceFacts: {
			[practice.practiceSlug]: {
				read: [{ source: "scm.pull-request.diff", read: 1, of: 2 }],
				agents: { asked: 2, failed: 1 },
				notCaptured: ["1 diagram"],
			},
		},
	};
	let historyReads = 0;
	let ownReads = 0;
	server.use(
		http.get(`${api}/my-reviews/${review.id}`, () => {
			ownReads += 1;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
		http.get(`${api}/members/me`, () => HttpResponse.json(ownMembership("ADMIN"))),
		http.get(`${api}/practices/reviews/${review.id}`, () => HttpResponse.json(operational)),
		http.get(`${api}/practices/reviews/${review.id}/coverage`, () =>
			HttpResponse.json({ contentState: "UNAVAILABLE", fileCount: null }),
		),
		http.get(`${api}/practices/reviews/${review.id}/steps`, () =>
			HttpResponse.json({ reviewId: review.id, contentState: "SHOWN", steps: [] }),
		),
		http.get(`${api}/practices/reviews/lineage`, () => {
			historyReads += 1;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
		http.get(`${api}/practices/reviews/${review.id}/trace`, () =>
			HttpResponse.json({
				...trace,
				content: {
					...trace.content,
					caseContext,
					calls: [call],
					results: { total: 2, shown: [entry, peer] },
				},
			}),
		),
		http.get(`${api}/practices/reviews/${earlier.id}/trace`, () =>
			HttpResponse.json({
				...trace,
				content: { ...trace.content, caseContext, results: { total: 1, shown: [before] } },
			}),
		),
		http.get(`${api}/practices/reviews/results/${before.id}`, () =>
			HttpResponse.json({
				...answer,
				...before,
				evidence: { citations: citations.map((cite) => ({ ...cite, quote: "return pending;" })) },
			}),
		),
		http.get(`${api}/practices/reviews/results/${entry.id}`, () =>
			HttpResponse.json({
				...answer,
				...entry,
				problems: [],
				evidence: { citations, openQuestions: [], search: null, inapplicability: null },
			}),
		),
		http.get(`${api}/practices/reviews/feedback`, () => HttpResponse.json({ content: [] })),
		http.get(`${api}/practices/items/${item.id}/trace`, () =>
			HttpResponse.json({
				item,
				events: [],
				practices: [],
				reviews: [{ ...review, createdAt: operational.createdAt }, earlier],
			}),
		),
	);
	renderRouteAtWithRouter(detail);
	const listing = await screen.findByRole("region", { name: "Results" }, ROUTE_RENDER_WAIT);
	await userEvent.click(within(listing).getByRole("button", { name: /Alex Rivera/u }));
	await screen.findByText("src/queue.ts · After", undefined, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: "Next file" }));
	await screen.findByText("src/worker.ts · After", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getByText("2 of 2 files with quotes")).not.toBeNull();
	await userEvent.click(screen.getByRole("button", { name: "By person" }));
	const practices = screen.getByRole("region", { name: "Practices" });
	await within(practices).findByText("Priya Nair");
	await within(practices).findByText("Alex Rivera");
	expect(screen.getByText("Read 1 of 2 files")).not.toBeNull();
	const results = screen.getByRole("region", { name: "Results at this place" });
	expect(within(results).getByRole("link", { name: practice.practiceName })).not.toBeNull();
	await userEvent.click(screen.getByRole("button", { name: /src\/queue.ts:14/u }));
	expect(screen.getByText("src/queue.ts · After")).not.toBeNull();
	const missing = screen
		.getByRole("button", { name: new RegExp(second.practiceName, "u") })
		.closest("li");
	expect(missing?.textContent).toContain("ran past the time");
	await userEvent.click(screen.getByRole("link", { name: "Agent call" }));
	await screen.findByText("A timeout stops the queue.", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("link", { name: /src\/hidden.ts/u })).toBeNull();
	expect(historyReads).toBe(0);
	await userEvent.click(screen.getByRole("button", { name: "Review history and delivery" }));
	await screen.findByText("Review history is unavailable.", undefined, ROUTE_RENDER_WAIT);
	expect(historyReads).toBe(1);
	await userEvent.click(
		screen.getByRole("link", { name: `src/queue.ts · ${practice.practiceName}` }),
	);
	await screen.findByText("src/queue.ts · After", undefined, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: /^Feedback\b/u }));
	await screen.findAllByText(/gives personal feedback only/u, undefined, ROUTE_RENDER_WAIT);
	const withoutFeedback = within(
		screen.getByRole("region", { name: "Results without feedback on the work" }),
	);
	expect(withoutFeedback.getByText("Alex Rivera")).not.toBeNull();
	expect(withoutFeedback.getByText("Priya Nair")).not.toBeNull();
	expect(ownReads).toBe(0);
	await userEvent.click(screen.getByRole("button", { name: /^Changes\b/u }));
	await screen.findByText("Previous review", undefined, ROUTE_RENDER_WAIT);
	expect(screen.getByRole("columnheader", { name: "This review" })).not.toBeNull();
	await screen.findAllByText("Quoted text changed", undefined, ROUTE_RENDER_WAIT);
});

it("keeps a different person’s result out of every tab of an own review", async () => {
	servesOwnReview();
	const otherResult = "97000000-0000-4000-8000-000000000001";
	let otherReads = 0;
	server.use(
		http.get(`${api}/my-reviews/${review.id}/steps`, () =>
			HttpResponse.json({ reviewId: review.id, contentState: "SHOWN", steps: [] }),
		),
		http.get(`${api}/practices/results/${otherResult}`, () => {
			otherReads += 1;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
		http.get(`${api}/practices/reviews/${review.id}/trace`, () => {
			otherReads += 1;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
	);
	renderRouteAtWithRouter(`${detail}?result=${otherResult}`);
	await screen.findByText(metOwnResult.practiceName, undefined, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: /^Workflow\b/u }));
	await screen.findByText(
		"No steps were recorded for the practices shown to you.",
		undefined,
		ROUTE_RENDER_WAIT,
	);
	await userEvent.click(screen.getByRole("button", { name: /^Feedback\b/u }));
	await screen.findByRole("link", { name: "Feedback on your work" }, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: /^Changes\b/u }));
	await screen.findByRole("link", { name: "Open the work and its history" }, ROUTE_RENDER_WAIT);
	expect(otherReads).toBe(0);
});

it("gives a colleague the same answer for a private and an unknown review", async () => {
	let staffReads = 0;
	server.use(
		http.get(`${api}/my-reviews/:reviewId`, () =>
			HttpResponse.json({ status: 404 }, { status: 404 }),
		),
		http.get(`${api}/practices/reviews/:reviewId`, () => {
			staffReads += 1;
			return HttpResponse.json({ status: 403 }, { status: 403 });
		}),
	);
	renderRouteAtWithRouter(detail);
	await screen.findByText("We could not find the review", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Only the person can read the results.")).toBeNull();
	expect(staffReads).toBe(0);
});
