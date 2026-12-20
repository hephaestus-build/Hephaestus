import { focusManager, QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { PRACTICE_REVIEW_READS } from "@/areas/reviews/admin/practice-reviews/review-search";
import { server } from "@/mocks/server";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { apiPathOf } from "@/test/api-path";

import { useReviewTabCounts } from "./use-review-tab-counts";

const MINUTE = 60_000;
const RETRY_DELAY = 1000;
const initial = { reviews: 10, results: 20, problems: 25, feedback: 30 };
const updated = { reviews: 11, results: 22, problems: 27, feedback: 33 };
const unknown = {
	reviews: undefined,
	results: undefined,
	problems: undefined,
	feedback: undefined,
};

function countReads() {
	let totals = initial;
	let nextStatus: number | undefined;
	const reads: URL[] = [];
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices/reviews/tab-counts", ({ request }) => {
			reads.push(new URL(request.url));
			const status = nextStatus;
			nextStatus = undefined;
			return status === undefined
				? HttpResponse.json(totals)
				: HttpResponse.json({ status }, { status });
		}),
	);
	return {
		reads,
		change: () => {
			totals = updated;
		},
		failNext: (status: number) => {
			nextStatus = status;
		},
	};
}

function mountCounts() {
	const client = new QueryClient({
		defaultOptions: { queries: { refetchOnWindowFocus: false, retryDelay: RETRY_DELAY } },
	});
	const hook = renderHook(
		({ workspaceSlug, practiceSlug }) =>
			useReviewTabCounts(workspaceSlug, { practiceSlug: [practiceSlug], from: "2026-09-01" }),
		{
			initialProps: { workspaceSlug: "demo", practiceSlug: "testing" },
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	return { ...hook, client };
}

async function advance(ms: number) {
	await act(async () => {
		await vi.advanceTimersByTimeAsync(ms);
	});
}

beforeEach(() => {
	vi.useFakeTimers({ shouldAdvanceTime: true });
	focusManager.setFocused(true);
});

afterEach(() => {
	cleanup();
	focusManager.setFocused(undefined);
	vi.useRealTimers();
});

describe("practice review tab totals", () => {
	it("reads the four totals with one scoped request on mount and one after a visible minute", async () => {
		const wire = countReads();
		const { result, client } = mountCounts();
		try {
			await waitFor(() => expect(result.current).toStrictEqual(initial));
			wire.change();
			await advance(MINUTE);
			await waitFor(() => expect(result.current).toStrictEqual(updated));
			expect(wire.reads).toHaveLength(2);
			for (const url of wire.reads) {
				expect(apiPathOf(url)).toBe("/workspaces/demo/practices/reviews/tab-counts");
				expect(new Set(url.searchParams.keys())).toStrictEqual(new Set(["from", "practiceSlug"]));
				expect(url.searchParams.get("practiceSlug")).toBe("testing");
			}
		} finally {
			cleanup();
			client.clear();
		}
	});

	it("keeps existing totals without polling a hidden page and refreshes once visible", async () => {
		const wire = countReads();
		const { result, client } = mountCounts();
		try {
			await waitFor(() => expect(result.current).toStrictEqual(initial));
			wire.change();
			focusManager.setFocused(false);
			await advance(MINUTE);
			expect(wire.reads).toHaveLength(1);
			expect(result.current).toStrictEqual(initial);
			focusManager.setFocused(true);
			await advance(MINUTE);
			await waitFor(() => expect(result.current).toStrictEqual(updated));
			expect(wire.reads).toHaveLength(2);
		} finally {
			cleanup();
			client.clear();
		}
	});

	it("keeps the previous counts through a transient failure and displays the retry's answer", async () => {
		const wire = countReads();
		const { result, client } = mountCounts();
		try {
			await waitFor(() => expect(result.current).toStrictEqual(initial));
			wire.change();
			wire.failNext(503);
			await advance(MINUTE);
			await waitFor(() => expect(wire.reads).toHaveLength(2));
			expect(result.current).toStrictEqual(initial);
			await advance(RETRY_DELAY);
			await waitFor(() => expect(result.current).toStrictEqual(updated));
			expect(wire.reads).toHaveLength(3);
		} finally {
			cleanup();
			client.clear();
		}
	});

	it("clears cached totals on refusal without retrying", async () => {
		const wire = countReads();
		const { result, client } = mountCounts();
		try {
			await waitFor(() => expect(result.current).toStrictEqual(initial));
			wire.failNext(403);
			await advance(MINUTE);
			await waitFor(() => expect(result.current).toStrictEqual(unknown));
			await advance(RETRY_DELAY * 4);
			expect(wire.reads).toHaveLength(2);
			expect(
				client
					.getQueryCache()
					.getAll()
					.map((query) => query.state.data),
			).toStrictEqual([undefined]);
		} finally {
			cleanup();
			client.clear();
		}
	});

	it("refreshes after workspace writes and waits for each scope and workspace's own counts", async () => {
		const wire = countReads();
		const { result, client, rerender } = mountCounts();
		try {
			await waitFor(() => expect(result.current).toStrictEqual(initial));
			wire.change();
			await act(async () => {
				await invalidateWorkspaceReads(client, "other", PRACTICE_REVIEW_READS);
				await invalidateWorkspaceReads(client, "demo", PRACTICE_REVIEW_READS);
			});
			await waitFor(() => expect(result.current).toStrictEqual(updated));
			expect(wire.reads).toHaveLength(2);

			rerender({ workspaceSlug: "demo", practiceSlug: "design" });
			expect(result.current).toStrictEqual(unknown);
			await waitFor(() => expect(result.current).toStrictEqual(updated));
			rerender({ workspaceSlug: "other", practiceSlug: "design" });
			expect(result.current).toStrictEqual(unknown);
			await waitFor(() => expect(result.current).toStrictEqual(updated));
			expect(wire.reads).toHaveLength(4);
		} finally {
			cleanup();
			client.clear();
		}
	});
});
