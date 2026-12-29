import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { assert, describe, expect, it, vi } from "vitest";

import {
	getReviewOverviewQueryKey,
	getReviewTabCountsQueryKey,
	listReviewsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { ReviewCall, ReviewDetail } from "@/api/types.gen";
import {
	personalReview,
	reviewDetailCompleted,
	reviewFeedback,
	withheldReview,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import {
	callJournal,
	reviewCall,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
import { ACTIVE_REVIEW_POLL_MS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { server } from "@/mocks/server";

import { type ReviewController, useReviewController } from "./use-review-controller";

const reviewId = reviewDetailCompleted.id;

function withProcessing(review: ReviewDetail, processingStatus: "PENDING" | "DONE"): ReviewDetail {
	return {
		...review,
		runtime: {
			firstStartedAt: null,
			jobs: (review.runtime?.jobs ?? []).map((job) => ({ ...job, processingStatus })),
		},
	};
}

/** The read of whether a review of one work is queued or running. */
function activeOf(itemId: string) {
	return listReviewsQueryKey({
		path: { workspaceSlug: "demo" },
		query: { itemId, status: ["QUEUED", "RUNNING"], size: 1 },
	});
}

function render(client: QueryClient) {
	return renderHook(() => useReviewController("demo", reviewId), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
}

function processingOf(controller: ReviewController): string | undefined {
	return controller.review.status === "ready"
		? controller.review.review.runtime?.jobs[0]?.processingStatus
		: undefined;
}

describe("a review whose results are still processed", () => {
	it("polls until processing ends, then reads its feedback checks, row and work's reviews again", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const rowKey = listReviewsQueryKey({
			path: { workspaceSlug: "demo" },
			query: { reviewId, size: 1 },
		});
		const countKey = getReviewTabCountsQueryKey({
			path: { workspaceSlug: "demo" },
			query: { reviewId },
		});
		const otherCountKey = getReviewTabCountsQueryKey({
			path: { workspaceSlug: "other" },
			query: { reviewId },
		});
		const workKey = activeOf(reviewDetailCompleted.item.id);
		const otherWorkKey = activeOf(`${reviewDetailCompleted.item.id}0`);
		let checksRead = 0;
		server.use(
			http.get(
				"*/workspaces/demo/practices/reviews/:reviewId",
				() => HttpResponse.json(withProcessing(reviewDetailCompleted, "PENDING")),
				{ once: true },
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
				HttpResponse.json(withProcessing(reviewDetailCompleted, "DONE")),
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId/feedback-checks", () => {
				checksRead += 1;
				return HttpResponse.json([]);
			}),
		);
		// The next poll comes on a timer: the test moves the clock to it instead of waiting it out.
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const { result, unmount } = render(client);
		try {
			await waitFor(() =>
				expect(result.current.feedbackChecks).toStrictEqual({ status: "ready", checks: [] }),
			);
			await waitFor(() => expect(processingOf(result.current)).toBe("PENDING"));
			const before = checksRead;
			for (const key of [rowKey, workKey, otherWorkKey, countKey, otherCountKey]) {
				client.setQueryData(key, { content: [] });
			}
			await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
			await waitFor(() => expect(processingOf(result.current)).toBe("DONE"));
			await waitFor(() => expect(checksRead).toBeGreaterThan(before));
			expect(client.getQueryState(rowKey)?.isInvalidated).toBe(true);
			expect(client.getQueryState(countKey)?.isInvalidated).toBe(true);
			expect(client.getQueryState(otherCountKey)?.isInvalidated).toBe(false);
			// Whether a review of the same work is still active is asked again; other work is not.
			expect(client.getQueryState(workKey)?.isInvalidated).toBe(true);
			expect(client.getQueryState(otherWorkKey)?.isInvalidated).toBe(false);
		} finally {
			unmount();
			client.clear();
			vi.useRealTimers();
		}
	});
});

/** Serves the review and the current state of one call. */
function serveCall(status: ReviewDetail["status"], call: ReviewCall) {
	server.use(
		http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
			HttpResponse.json({ ...reviewDetailCompleted, status }),
		),
		http.get("*/workspaces/demo/practices/reviews/:reviewId/feedback-checks", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/demo/practices/reviews/:reviewId/calls", () =>
			HttpResponse.json(callJournal(reviewId, [call])),
		),
	);
}

function callStateOf(controller: ReviewController): string | undefined {
	return controller.calls.status === "ready" ? controller.calls.journal.calls[0]?.state : undefined;
}

function step(controller: ReviewController) {
	return controller.review.status === "ready"
		? controller.review.review.practices[0]?.failures?.steps[0]
		: undefined;
}
describe("the calls of a review", () => {
	it("checks a settled failure again on opening and removes its text when the call is cleared", async () => {
		const client = new QueryClient({
			defaultOptions: { queries: { retry: false, staleTime: Infinity } },
		});
		const call = reviewCall("failed", { state: "FAILED", kind: "WORKFLOW" });
		serveCall("COMPLETE", call);
		let contents: { contentState: string; message?: string; at?: string } = {
			contentState: "KEPT",
			message: "Private words",
			at: "workflow.ts:5",
		};
		const failure = () => ({
			total: 1,
			steps: [
				{
					id: call.id,
					reason: "WORKFLOW_FAILED",
					itemCount: 1,
					...contents,
				},
			],
		});
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
				HttpResponse.json({
					...reviewDetailCompleted,
					practices: reviewDetailCompleted.practices.map((p) => ({ ...p, failures: failure() })),
				}),
			),
		);
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const first = render(client);
		try {
			await waitFor(() => expect(step(first.result.current)?.message).toBe("Private words"));
			first.unmount();
			const again = render(client);
			try {
				expect(step(again.result.current)?.message).toBeUndefined();
				await waitFor(() => expect(step(again.result.current)?.message).toBe("Private words"));
				contents = { contentState: "DELETED" };
				await act(async () => {
					await vi.advanceTimersByTimeAsync(15_000);
				});
				await waitFor(() => expect(step(again.result.current)?.contentState).toBe("DELETED"));
				expect(step(again.result.current)?.message).toBeUndefined();
				expect(step(again.result.current)?.at).toBeUndefined();
			} finally {
				again.unmount();
			}
		} finally {
			client.clear();
			vi.useRealTimers();
		}
	});

	it("are read again when the review ends, so no call stays running on the page", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		serveCall("RUNNING", reviewCall("check-practice", { state: "RUNNING", endedAt: null }));
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const { result, unmount } = render(client);
		try {
			await waitFor(() => expect(callStateOf(result.current)).toBe("RUNNING"));
			await waitFor(() => expect(result.current.review.status).toBe("ready"));
			serveCall("COMPLETE", reviewCall("check-practice"));
			await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
			await waitFor(() => expect(callStateOf(result.current)).toBe("SUCCEEDED"));
		} finally {
			unmount();
			client.clear();
			vi.useRealTimers();
		}
	});
});

describe("what the observations of a review say", () => {
	it("is a part of its own: the review stands when it cannot be read", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
				HttpResponse.json(reviewDetailCompleted),
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId/feedback-checks", () =>
				HttpResponse.json([]),
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId/trace", () =>
				HttpResponse.json({ status: 404 }, { status: 404 }),
			),
		);
		const { result, unmount } = render(client);
		await waitFor(() => expect(result.current.trace?.status).toBe("error"));
		expect(result.current.review.status).toBe("ready");
		unmount();
		client.clear();
	});

	it("is read when the page opens and again when the review ends, not while it runs", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		let status: ReviewDetail["status"] = "RUNNING";
		let reviewReads = 0;
		let traceReads = 0;
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () => {
				reviewReads += 1;
				// Its processing goes on after the end, as it does until the feedback is out.
				return HttpResponse.json({ ...withProcessing(reviewDetailCompleted, "PENDING"), status });
			}),
			http.get("*/workspaces/demo/practices/reviews/:reviewId/feedback-checks", () =>
				HttpResponse.json([]),
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId/trace", () => {
				traceReads += 1;
				return HttpResponse.json({ status: 404 }, { status: 404 });
			}),
		);
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const { unmount } = render(client);
		try {
			await waitFor(() => expect(traceReads).toBe(1));
			const before = reviewReads;
			await vi.advanceTimersByTimeAsync(3 * ACTIVE_REVIEW_POLL_MS);
			await waitFor(() => expect(reviewReads).toBeGreaterThan(before));
			expect(traceReads).toBe(1);

			status = "COMPLETE";
			await vi.advanceTimersByTimeAsync(ACTIVE_REVIEW_POLL_MS);
			await waitFor(() => expect(traceReads).toBe(2));
			await vi.advanceTimersByTimeAsync(3 * ACTIVE_REVIEW_POLL_MS);
			expect(traceReads).toBe(2);
		} finally {
			unmount();
			client.clear();
			vi.useRealTimers();
		}
	});

	it("is not asked for where the review keeps its observations private", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		let asked = 0;
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
				HttpResponse.json(personalReview(reviewDetailCompleted)),
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId/feedback-checks", () =>
				HttpResponse.json([]),
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId/trace", () => {
				asked += 1;
				return HttpResponse.json({ status: 404 }, { status: 404 });
			}),
		);
		const { result, unmount } = render(client);
		await waitFor(() => expect(result.current.review.status).toBe("ready"));
		expect(result.current.trace).toBeUndefined();
		expect(asked).toBe(0);
		unmount();
		client.clear();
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
			http.get("*/workspaces/demo/practices/reviews/:reviewId/feedback-checks", () =>
				HttpResponse.json([]),
			),
		);
		const { result, unmount } = render(client);
		try {
			await waitFor(() =>
				expect(result.current.nothingPosted).toBe(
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

describe("cancelling a review", () => {
	it("reads every review read again, since the answer is the review's summary", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const overviewKey = getReviewOverviewQueryKey({ path: { workspaceSlug: "demo" } });
		let cancelled = 0;
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
				HttpResponse.json(reviewDetailCompleted),
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId/feedback-checks", () =>
				HttpResponse.json([]),
			),
			http.post("*/workspaces/demo/practices/reviews/:reviewId/cancel", () => {
				cancelled += 1;
				return HttpResponse.json(reviewDetailCompleted);
			}),
		);
		const { result, unmount } = render(client);
		try {
			await waitFor(() => expect(result.current.review.status).toBe("ready"));
			client.setQueryData(overviewKey, {});
			act(() => result.current.cancellation.onCancel());
			await waitFor(() => expect(cancelled).toBe(1));
			await waitFor(() => expect(client.getQueryState(overviewKey)?.isInvalidated).toBe(true));
		} finally {
			unmount();
			client.clear();
		}
	});
});

describe("a refused review read", () => {
	it.each([401, 403, 404, 409, 428])(
		"asks once for review and feedback checks after HTTP %s",
		async (status) => {
			const client = new QueryClient({ defaultOptions: { queries: { retryDelay: 0 } } });
			let reviewReads = 0;
			let checkReads = 0;
			server.use(
				http.get("*/workspaces/demo/practices/reviews/:reviewId", () => {
					reviewReads += 1;
					return HttpResponse.json({ status }, { status });
				}),
				http.get("*/workspaces/demo/practices/reviews/:reviewId/feedback-checks", () => {
					checkReads += 1;
					return HttpResponse.json({ status }, { status });
				}),
			);
			const { result, unmount } = render(client);
			try {
				await waitFor(() => expect(result.current.review.status).toBe("error"));
				await waitFor(() => expect(result.current.feedbackChecks.status).toBe("error"));
				expect(reviewReads).toBe(1);
				expect(checkReads).toBe(1);
			} finally {
				unmount();
				client.clear();
			}
		},
	);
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
	const POLL_WITH_RETRIES_MS = ACTIVE_REVIEW_POLL_MS + 8000;

	/** Loads a running review with a call and its checks, then lets every next read answer `next`. */
	async function loadedThen(next: () => Response, verify: (read: Loaded) => Promise<void>) {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const review = answer(() => HttpResponse.json(RUNNING));
		const parts = [
			["feedback-checks", answer(() => HttpResponse.json([]))],
			["trace", answer(problem(404))],
			[
				"calls",
				answer(() => HttpResponse.json(callJournal(reviewId, [reviewCall("check-practice")]))),
			],
		] as const;
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", review.serve),
			...parts.map(([path, part]) =>
				http.get(`*/workspaces/demo/practices/reviews/:reviewId/${path}`, part.serve),
			),
		);
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const { result, unmount } = render(client);
		try {
			await waitFor(() => expect(result.current.review.status).toBe("ready"));
			await waitFor(() => expect(callStateOf(result.current)).toBe("SUCCEEDED"));
			const become = (later: () => Response) => {
				review.become(later);
				for (const [, part] of parts) {
					part.become(later);
				}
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
			expect(current().trace).toBeUndefined();
			expect(current().coverage).toBeUndefined();
			expect(current().nothingPosted).toBeUndefined();
		});
	});
});
