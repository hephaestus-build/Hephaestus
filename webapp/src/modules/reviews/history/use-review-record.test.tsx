import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";

import {
	getReviewOverviewQueryKey,
	getReviewTabCountsQueryKey,
	listReviewsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { reviewDetailCompleted } from "@/mocks/fixtures/review-records";
import { server } from "@/mocks/server";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";

import { useReviewRecord } from "./use-review-record";

const reviewId = reviewDetailCompleted.id;

/** The read of whether a review of one work is queued or running. */
function activeOf(itemId: string) {
	return listReviewsQueryKey({
		path: { workspaceSlug: "demo" },
		query: { itemId, status: ["QUEUED", "RUNNING"], size: 1 },
	});
}

function render(client: QueryClient) {
	return renderHook(() => useReviewRecord("demo", reviewId), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
}

describe("a review that runs", () => {
	it("polls until it ends, then reads its row and work's reviews again", async () => {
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
		server.use(
			http.get(
				"*/workspaces/demo/practices/reviews/:reviewId",
				() => HttpResponse.json({ ...reviewDetailCompleted, status: "RUNNING" }),
				{ once: true },
			),
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
				HttpResponse.json(reviewDetailCompleted),
			),
		);
		// The next poll comes on a timer: the test moves the clock to it instead of waiting it out.
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const { result, unmount } = render(client);
		try {
			await waitFor(() => expect(result.current.reviewQuery.data?.status).toBe("RUNNING"));
			for (const key of [rowKey, workKey, otherWorkKey, countKey, otherCountKey]) {
				client.setQueryData(key, { content: [] });
			}
			await vi.advanceTimersByTimeAsync(ACTIVE_POLL_MS);
			await waitFor(() => expect(result.current.reviewQuery.data?.status).toBe("COMPLETE"));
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

describe("cancelling a review", () => {
	it("reads every review read again, since the answer is the review's summary", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const overviewKey = getReviewOverviewQueryKey({ path: { workspaceSlug: "demo" } });
		let cancelled = 0;
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () =>
				HttpResponse.json(reviewDetailCompleted),
			),
			http.post("*/workspaces/demo/practices/reviews/:reviewId/cancel", () => {
				cancelled += 1;
				return HttpResponse.json(reviewDetailCompleted);
			}),
		);
		const { result, unmount } = render(client);
		try {
			await waitFor(() => expect(result.current.reviewQuery.isSuccess).toBe(true));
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
	it.each([401, 403, 404, 409, 428])("asks once for the review after HTTP %s", async (status) => {
		const client = new QueryClient({ defaultOptions: { queries: { retryDelay: 0 } } });
		let reviewReads = 0;
		server.use(
			http.get("*/workspaces/demo/practices/reviews/:reviewId", () => {
				reviewReads += 1;
				return HttpResponse.json({ status }, { status });
			}),
		);
		const { result, unmount } = render(client);
		try {
			await waitFor(() => expect(result.current.reviewQuery.isError).toBe(true));
			expect(reviewReads).toBe(1);
		} finally {
			unmount();
			client.clear();
		}
	});
});
