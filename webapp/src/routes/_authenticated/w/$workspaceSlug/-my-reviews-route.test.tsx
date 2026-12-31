import { focusManager } from "@tanstack/react-query";
import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeAll, beforeEach, expect, it, vi } from "vitest";

import {
	callDetails,
	callJournal,
	reviewCall,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { ownItemTrace, metOwnResult } from "@/areas/reviews/practice-trace/fixtures";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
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

async function follow(linked = false, privateCall = false) {
	const { review, item } = ownItemTrace;
	let state: "RUNNING" | "COMPLETE" | "lost" = "RUNNING";
	let feedbackWriting: "FAILED" | undefined;
	let callReads = 0;
	const staffRead = vi.fn(() => HttpResponse.json({ status: 403 }, { status: 403 }));
	const personal = reviewCall("Write practice page feedback", { id: "private-call" });
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:review/calls", staffRead),
		http.get("*/workspaces/acme/practices/reviews/:review/calls/:id", staffRead),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
		),
		http.get("*/workspaces/acme/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/acme/conversation", () =>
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
		http.get("*/workspaces/acme/my-reviews/:review/calls", ({ request }) => {
			expect(new URL(request.url).searchParams.get("itemId")).toBe(item.id);
			callReads += 1;
			return HttpResponse.json(
				callJournal(review.id, [
					reviewCall("Read the change", { contentState: "HIDDEN" }),
					...(privateCall ? [personal] : []),
					...(callReads > 1 ? [reviewCall("Check the change", { contentState: "HIDDEN" })] : []),
					...(state === "COMPLETE"
						? [reviewCall("Return the result", { contentState: "HIDDEN" })]
						: []),
				]),
			);
		}),
		http.get("*/workspaces/acme/my-reviews/:review/calls/private-call", ({ request }) => {
			expect(new URL(request.url).searchParams.get("itemId")).toBe(item.id);
			return HttpResponse.json({ ...callDetails(personal), answer: { text: "Own feedback text" } });
		}),
		http.get("*/workspaces/acme/practices/items/:item/own-trace", () => {
			reads += 1;
			return state === "lost"
				? HttpResponse.json({ status: 404 }, { status: 404 })
				: HttpResponse.json({
						...ownItemTrace,
						runs: [],
						outcomes: [],
						results: [metOwnResult],
						live: {
							status: state,
							feedbackWriting,
							stopping: false,
							practices: [
								{ name: "Waiting practice", slug: metOwnResult.practiceSlug, status: "RUNNING" },
							],
						},
					});
		}),
	);
	renderRouteAt(linked ? `${path}?review=${review.id}/${item.id}` : path);
	const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
	if (!linked) {
		await user.click(await screen.findByRole("button", { name: /1423/u }, ROUTE_RENDER_WAIT));
	}
	await screen.findByText("Waiting practice", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Met")).toBeNull();
	return {
		staffRead,
		user,
		finish: (writing?: "FAILED") => {
			state = "COMPLETE";
			feedbackWriting = writing;
		},
		revoke: () => {
			state = "lost";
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
	await vi.advanceTimersByTimeAsync(3 * ACTIVE_REVIEW_POLL_MS);
	expect(reads).toBe(hidden);

	finish();
	focusManager.setFocused(true);
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText("Met");
	expect(screen.getAllByText(metOwnResult.practiceName)).toHaveLength(1);
	const ended = reads;
	await vi.advanceTimersByTimeAsync(3 * ACTIVE_REVIEW_POLL_MS);
	expect(reads).toBe(ended);
});

it("keeps observations visible when feedback writing fails", async () => {
	const { finish } = await follow();
	finish("FAILED");
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText("No feedback was written for this review.");
	expect(screen.getByText("Met")).not.toBeNull();
});

it("opens an own feedback call and removes its content when access ends", async () => {
	const { staffRead, user, revoke } = await follow(false, true);
	await user.click(
		await screen.findByRole("button", { name: "Call details for Write practice page feedback" }),
	);
	await screen.findByText(/Own feedback text/u, {}, ROUTE_RENDER_WAIT);
	revoke();
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText(/This review is unavailable/u);
	expect(screen.queryByText(/Own feedback text/u)).toBeNull();
	expect(staffRead).not.toHaveBeenCalled();
});

it("follows the calls while the review runs and reads the last ones at its end", async () => {
	const { finish, staffRead } = await follow();
	await screen.findByText("Read the change");
	expect(screen.queryByText("Check the change")).toBeNull();
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText("Check the change");
	finish();
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText("Return the result");
	expect(screen.queryByRole("button", { name: /Call details for/u })).toBeNull();
	expect(staffRead).not.toHaveBeenCalled();
});

it("removes the practice and its calls and stops when the read refuses access", async () => {
	const { revoke } = await follow(true);
	await screen.findByText("Read the change");
	revoke();
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText(/This review is unavailable/u);
	expect(screen.queryByText("Waiting practice")).toBeNull();
	expect(screen.queryByText("Read the change")).toBeNull();
	const refused = reads;
	await vi.advanceTimersByTimeAsync(3 * ACTIVE_REVIEW_POLL_MS);
	expect(reads).toBe(refused);
});

it("keeps a linked review outside the current page through a temporary failure", async () => {
	await follow(true);
	server.use(
		http.get("*/workspaces/acme/practices/items/:item/own-trace", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
	);
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText(/Reviews are not updating/u, {}, ROUTE_RENDER_WAIT);
	expect(screen.getByText("Waiting practice")).not.toBeNull();
});
