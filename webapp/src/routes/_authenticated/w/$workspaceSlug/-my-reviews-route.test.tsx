import { focusManager } from "@tanstack/react-query";
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeAll, beforeEach, expect, it, vi } from "vitest";

import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { reviewStep } from "@/areas/reviews/admin/practice-reviews/review-step-fixtures";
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

async function follow(linked = false, codeHost = true) {
	const { review, item } = ownItemTrace;
	let state: "RUNNING" | "COMPLETE" | "lost" = "RUNNING";
	let stepReads = 0;
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("acme", {
					practicesEnabled: true,
					providerType: codeHost ? "GITHUB" : undefined,
				}),
			]),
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
								label: item.label,
								status: "RUNNING",
								createdAt: review.createdAt,
							},
						],
			}),
		),
		http.get("*/workspaces/acme/my-reviews/:review/steps", ({ request }) => {
			expect(new URL(request.url).searchParams.get("itemId")).toBe(item.id);
			stepReads += 1;
			return HttpResponse.json({
				reviewId: review.id,
				contentState: "SHOWN",
				steps: [
					reviewStep("read-change"),
					...(stepReads > 1 ? [reviewStep("judge-change")] : []),
					...(state === "COMPLETE" ? [reviewStep("report-result")] : []),
				],
			});
		}),
		http.get("*/workspaces/acme/practices/items/:item/own-trace", () => {
			reads += 1;
			return state === "lost"
				? HttpResponse.json({ status: 404 }, { status: 404 })
				: HttpResponse.json({
						...ownItemTrace,
						results: [metOwnResult],
						live: {
							status: state,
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
		finish: () => {
			state = "COMPLETE";
		},
		revoke: () => {
			state = "lost";
		},
	};
}

it("keeps code work tabs out of a linked review in a workspace without a code host", async () => {
	await follow(true, false);
	expect(screen.queryByRole("navigation", { name: "Work", exact: true })).toBeNull();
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

it("follows the steps while the review runs and reads the last ones at its end", async () => {
	const { finish } = await follow();
	await screen.findByText("read-change");
	expect(screen.queryByText("judge-change")).toBeNull();
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText("judge-change");
	finish();
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText("report-result");
});

it("removes the practice and its steps and stops when the read refuses access", async () => {
	const { revoke } = await follow(true);
	await screen.findByText("read-change");
	revoke();
	await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
	await screen.findByText(/This review is unavailable/u);
	expect(screen.queryByText("Waiting practice")).toBeNull();
	expect(screen.queryByText("read-change")).toBeNull();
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
