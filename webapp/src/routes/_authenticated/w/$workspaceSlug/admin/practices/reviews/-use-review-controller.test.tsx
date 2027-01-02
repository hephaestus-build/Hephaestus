import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { assert, describe, expect, it, vi } from "vitest";

import type { ReviewCall, ReviewDetail } from "@/api/types.gen";
import {
	reviewDetailCompleted,
	reviewFeedback,
	withheldReview,
} from "@/mocks/fixtures/review-records";
import { server } from "@/mocks/server";
import { callJournal, reviewCall } from "@/modules/evaluation/traces/review-call-fixtures";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

import { type ReviewController, useReviewController } from "./-use-review-controller";

const reviewId = reviewDetailCompleted.id;

function render(client: QueryClient) {
	return renderHook(() => useReviewController("demo", reviewId), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
}

/** Serves the review and the current state of one call. */
function serveCall(status: ReviewDetail["status"], call: ReviewCall) {
	server.use(
		http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
			HttpResponse.json({ ...reviewDetailCompleted, status }),
		),
		http.get("*/workspaces/demo/evaluation/traces/reviews/:reviewId/calls", () =>
			HttpResponse.json(callJournal(reviewId, [call])),
		),
	);
}

function callStateOf(controller: ReviewController): string | undefined {
	return controller.calls.status === "ready" ? controller.calls.journal.calls[0]?.state : undefined;
}

describe("the calls of a review", () => {
	it("are read again when the review ends, so no call stays running on the page", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		serveCall("RUNNING", reviewCall("check-practice", { state: "RUNNING", endedAt: null }));
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const { result, unmount } = render(client);
		try {
			await waitFor(() => expect(callStateOf(result.current)).toBe("RUNNING"));
			await waitFor(() => expect(result.current.review.status).toBe("ready"));
			serveCall("COMPLETE", reviewCall("check-practice"));
			await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
			await waitFor(() => expect(callStateOf(result.current)).toBe("SUCCEEDED"));
		} finally {
			unmount();
			client.clear();
			vi.useRealTimers();
		}
	});
});

describe("a review with withheld feedback", () => {
	it("says why nothing was posted, from its feedback for the work alone", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		let asked: URLSearchParams | undefined;
		server.use(
			http.get("*/workspaces/demo/practices/reviews/feedback", ({ request }) => {
				asked = new URL(request.url).searchParams;
				return HttpResponse.json({
					content: [
						{
							...reviewFeedback[0],
							destination: "ON_WORK",
							state: "WITHHELD",
							stopReason: "WORK_COPY_OFF",
						},
					],
					page: 0,
					size: 100,
					totalElements: 1,
					totalPages: 1,
				});
			}),
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
				HttpResponse.json({
					...reviewDetailCompleted,
					feedback: { ...reviewDetailCompleted.feedback, withheld: 1 },
				}),
			),
		);
		const { result, unmount } = render(client);
		try {
			await waitFor(() =>
				expect(result.current.workFeedback).toBe(
					"Nothing was posted on the work. Posting on the work is off here, so no copy went to the work.",
				),
			);
			expect(asked?.get("reviewId")).toBe(reviewId);
			expect(asked?.getAll("destination")).toStrictEqual(["ON_WORK"]);
		} finally {
			unmount();
			client.clear();
		}
	});
});

const lost = () => HttpResponse.error();
const problem = (status: number) => () => HttpResponse.json({ status }, { status });
const answer = (first: () => Response) => {
	let read = first;
	return { serve: () => read(), become: (later: () => Response) => (read = later) };
};

describe("a loaded review whose next read fails", () => {
	const RUNNING: ReviewDetail = { ...reviewDetailCompleted, status: "RUNNING" };
	/** One poll, and the client's three retries of a failed read after 1, 2 and 4 seconds. */
	const POLL_WITH_RETRIES_MS = ACTIVE_POLL_MS + 8000;

	/** Loads a running review with a call and its checks, then lets every next read answer `next`. */
	async function loadedThen(next: () => Response, verify: (read: Loaded) => Promise<void>) {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const review = answer(() => HttpResponse.json(RUNNING));
		const trace = answer(problem(404));
		const calls = answer(() =>
			HttpResponse.json(callJournal(reviewId, [reviewCall("check-practice")])),
		);
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", review.serve),
			http.get("*/workspaces/demo/evaluation/traces/reviews/:reviewId", trace.serve),
			http.get("*/workspaces/demo/evaluation/traces/reviews/:reviewId/calls", calls.serve),
		);
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const { result, unmount } = render(client);
		try {
			await waitFor(() => expect(result.current.review.status).toBe("ready"));
			await waitFor(() => expect(callStateOf(result.current)).toBe("SUCCEEDED"));
			const become = (later: () => Response) => {
				review.become(later);
				trace.become(later);
				calls.become(later);
			};
			become(next);
			await vi.advanceTimersByTimeAsync(POLL_WITH_RETRIES_MS);
			await verify({ current: () => result.current, review, become });
		} finally {
			unmount();
			client.clear();
			vi.useRealTimers();
		}
	}
	interface Loaded {
		current: () => ReviewController;
		review: { become: (later: () => Response) => void };
		become: (later: () => Response) => void;
	}

	it.each([
		["a lost connection", lost],
		["a server error", problem(503)],
	])(
		"keeps the last known state through %s and says so, until a read succeeds",
		async (_n, next) => {
			await loadedThen(next, async ({ current, become }) => {
				await waitFor(() => expect(current().refreshFailure).toBeDefined());
				expect(current().review).toMatchObject({ status: "ready", review: { id: reviewId } });
				expect(callStateOf(current())).toBe("SUCCEEDED");
				become(() => HttpResponse.json(RUNNING));
				await vi.advanceTimersByTimeAsync(POLL_WITH_RETRIES_MS);
				await waitFor(() => expect(current().review).toMatchObject({ status: "ready" }));
			});
		},
	);

	it.each([
		["a refusal of access", problem(403)],
		["an unknown review", problem(404)],
	])("removes it at once on %s, and no later lost connection brings it back", async (_n, next) => {
		await loadedThen(next, async ({ current, become }) => {
			await waitFor(() => expect(current().review.status).toBe("error"));
			expect(current().refreshFailure).toBeUndefined();
			become(lost);
			const { review } = current();
			assert(review.status === "error");
			act(() => review.onRetry());
			await vi.advanceTimersByTimeAsync(POLL_WITH_RETRIES_MS);
			await waitFor(() => {
				const now = current().review;
				assert(now.status === "error");
				expect(now.error).toBeInstanceOf(TypeError);
			});
			expect(callStateOf(current())).toBeUndefined();
		});
	});

	it("removes every part when the work may no longer be shown, also while the other reads fail", async () => {
		await loadedThen(lost, async ({ current, review }) => {
			await waitFor(() => expect(current().refreshFailure).toBeDefined());
			review.become(() => HttpResponse.json(withheldReview(RUNNING, "UNAVAILABLE")));
			await vi.advanceTimersByTimeAsync(POLL_WITH_RETRIES_MS);
			await waitFor(() =>
				expect(current().review).toMatchObject({ review: { contentState: "UNAVAILABLE" } }),
			);
			expect(callStateOf(current())).toBeUndefined();
			expect(current().workFeedback).toBeUndefined();
		});
	});
});
