import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, onTestFinished } from "vitest";

import {
	reviewDetailCompleted,
	reviewTraceOf,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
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
	await userEvent.click(await screen.findByRole("tab", { name: "Workflow" }, ROUTE_RENDER_WAIT));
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
				audience: { kind: "PERSONAL", teamProjectId: null },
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
	expect(screen.queryByText(metOwnResult.practiceName)).toBeNull();
	await userEvent.click(screen.getByRole("tab", { name: "Workflow" }));
	await screen.findByText("The workflow log is unavailable to you.");
	await userEvent.click(screen.getByRole("tab", { name: "Feedback" }));
	await screen.findByText("Feedback is unavailable to you.");
	await userEvent.click(screen.getByRole("tab", { name: "Changes" }));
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
				audience: { kind: "PERSONAL", teamProjectId: null },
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
	const operational = { ...reviewDetailCompleted, id: review.id };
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
	renderRouteAtWithRouter(detail);
	await userEvent.click(await screen.findByRole("tab", { name: "Workflow" }, ROUTE_RENDER_WAIT));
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
