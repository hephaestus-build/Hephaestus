import { focusManager } from "@tanstack/react-query";
import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeAll, beforeEach, expect, it, vi } from "vitest";

import { ownItemTrace } from "@/mocks/fixtures/review-items";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { loadRouteCode, renderRouteAt, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const path = "/w/acme/my-reviews";
beforeAll(async () => loadRouteCode(path), ROUTE_RENDER_WAIT.timeout);
// A repeated read comes on a timer: a test moves the clock to it instead of waiting it out.
beforeEach(() => {
	vi.useFakeTimers({ shouldAdvanceTime: true });
	reads = 0;
});
afterEach(() => {
	focusManager.setFocused(undefined);
	vi.useRealTimers();
});

/** The reads of the open review in this test. */
let reads = 0;

async function follow(linked = false) {
	const { review, item } = ownItemTrace;
	let state: "RUNNING" | "COMPLETE" | "lost" = "RUNNING";
	let receipt = false;
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces/acme/my-reviews", () =>
			HttpResponse.json({
				content: linked
					? []
					: [
							{
								reviewId: review.id,
								itemId: item.id,
								reference: item.reference,
								status: "RUNNING",
								createdAt: review.createdAt,
							},
						],
			}),
		),
		http.get("*/workspaces/acme/evaluation/traces/items/:item/mine", () => {
			reads += 1;
			return state === "lost"
				? HttpResponse.json({ status: 404 }, { status: 404 })
				: HttpResponse.json({
						...ownItemTrace,
						runs: [],
						outcomes: [],
						review: { ...review, status: state },
						live: receipt
							? null
							: {
									status: state,
									stopping: false,
									workflows: [{ key: "waiting", name: "Waiting workflow", state: "OPEN" }],
									practices: [],
								},
					});
		}),
	);
	renderRouteAt(linked ? `${path}?review=${review.id}/${item.id}` : path);
	const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
	if (!linked) {
		await user.click(await screen.findByRole("button", { name: /1423/u }, ROUTE_RENDER_WAIT));
	}
	await screen.findByText("Waiting workflow", {}, ROUTE_RENDER_WAIT);
	return {
		finish: () => {
			state = "COMPLETE";
		},
		revoke: () => {
			state = "lost";
		},
		keepOnlyTheReceipt: () => {
			receipt = true;
		},
	};
}

it("has its own title and leads back to Work", async () => {
	await follow();
	expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("My reviews");
	expect(screen.getByRole("link", { name: "Back to Work" }).getAttribute("href")).toBe(
		"/w/acme/work",
	);
	expect(within(screen.getByRole("main")).queryByRole("link", { name: "Workspace" })).toBeNull();
});

it("reads a running review again until it has ended, and never in a hidden tab", async () => {
	const { finish } = await follow();
	focusManager.setFocused(false);
	const hidden = reads;
	await vi.advanceTimersByTimeAsync(3 * ACTIVE_POLL_MS);
	expect(reads).toBe(hidden);

	finish();
	focusManager.setFocused(true);
	await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
	await screen.findByText(/^The review ran to the end\./u);
	expect(screen.getByRole("link", { name: "Open review" }).getAttribute("href")).toBe(
		`/w/acme/reviews/${ownItemTrace.review.id}`,
	);
	const ended = reads;
	await vi.advanceTimersByTimeAsync(3 * ACTIVE_POLL_MS);
	expect(reads).toBe(ended);
});

it("follows the state of a requested review, also without access to its work", async () => {
	const { finish, keepOnlyTheReceipt } = await follow();
	keepOnlyTheReceipt();
	await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
	await screen.findByText(/^You asked for this review\./u);
	expect(screen.queryByText("Waiting practice")).toBeNull();

	finish();
	await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
	await screen.findByText(/^The review ran to the end\./u);
	const ended = reads;
	await vi.advanceTimersByTimeAsync(3 * ACTIVE_POLL_MS);
	expect(reads).toBe(ended);
});

it("removes the practice and stops when the read refuses access", async () => {
	const { revoke } = await follow(true);
	revoke();
	await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
	await screen.findByText(/This review is unavailable/u);
	expect(screen.queryByText("Waiting workflow")).toBeNull();
	const refused = reads;
	await vi.advanceTimersByTimeAsync(3 * ACTIVE_POLL_MS);
	expect(reads).toBe(refused);
});

it("keeps a linked review outside the current page through a temporary failure", async () => {
	await follow(true);
	server.use(
		http.get("*/workspaces/acme/evaluation/traces/items/:item/mine", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
	);
	await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
	await screen.findByText(/Reviews are not updating/u, {}, ROUTE_RENDER_WAIT);
	expect(screen.getByText("Waiting workflow")).not.toBeNull();
});
