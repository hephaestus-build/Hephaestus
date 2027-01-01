import { QueryClient, QueryClientProvider, useInfiniteQuery } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import { createElement, type ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";

import { listReviewsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import { deferred } from "@/test/async";

import { type InfiniteQueryLike, pagedListState, useEarlierRows } from "./infinite-list";
import type { OffsetPage } from "./list-pages";

interface Row {
	id: string;
	status: string;
}

function query(
	overrides: Partial<InfiniteQueryLike<OffsetPage<Row>>>,
): InfiniteQueryLike<OffsetPage<Row>> {
	return {
		isPending: false,
		isError: false,
		isFetchNextPageError: false,
		isRefetchError: false,
		isFetching: false,
		error: null,
		data: {
			pages: [
				{ content: [{ id: "a", status: "QUEUED" }], page: 0, totalElements: 2, totalPages: 2 },
			],
			pageParams: [0],
		},
		hasNextPage: true,
		isFetchingNextPage: false,
		refetch: vi.fn(),
		fetchNextPage: vi.fn(),
		...overrides,
	};
}

describe("pagedListState", () => {
	it("marks the rows of the earlier filters stale while the new list is on its way", () => {
		const earlier = pagedListState(
			query({ isFetching: true, isPlaceholderData: true }),
			(row) => row.id,
			false,
		);
		expect(earlier).toMatchObject({ status: "ready", rows: [{ id: "a" }], isStale: true });

		const poll = pagedListState(query({ isFetching: true }), (row) => row.id, false);
		expect(poll).toMatchObject({ status: "ready", isRefreshing: true, isStale: false });
	});

	it("keeps the loaded rows when reading them again fails", () => {
		const state = pagedListState(
			query({ isError: true, isRefetchError: true, error: new TypeError("Failed to fetch") }),
			(row) => row.id,
			false,
		);

		expect(state).toMatchObject({ status: "ready", rows: [{ id: "a" }], total: 2 });
		expect("loadMoreError" in state).toBe(false);
	});

	it("keeps the next page error while the page loads again", () => {
		const error = new TypeError("Failed to fetch");
		const state = pagedListState(
			query({
				isError: true,
				isFetchNextPageError: true,
				isFetching: true,
				isFetchingNextPage: true,
				error,
			}),
			(row) => row.id,
			false,
		);

		expect(state).toMatchObject({
			status: "ready",
			rows: [{ id: "a" }],
			isLoadingMore: true,
			loadMoreError: error,
		});
	});

	it("keeps loading more while a next page retry waits for the tab to come back", () => {
		const error = new TypeError("Failed to fetch");
		const state = pagedListState(
			query({
				isError: true,
				isFetchNextPageError: true,
				isFetching: false,
				isFetchingNextPage: false,
				fetchStatus: "paused",
				error,
			}),
			(row) => row.id,
			true,
		);

		expect(state).toMatchObject({ status: "ready", isLoadingMore: true, loadMoreError: error });
	});

	it("keeps loading more while the first next-page request waits for its retry", () => {
		const state = pagedListState(query({ fetchStatus: "paused" }), (row) => row.id, true);

		expect(state).toMatchObject({ status: "ready", isLoadingMore: true });
		expect("loadMoreError" in state).toBe(false);
	});

	it("fails the list when its first page fails", () => {
		const state = pagedListState(
			query({ isError: true, error: new TypeError("Failed to fetch"), data: undefined }),
			(row) => row.id,
			false,
		);

		expect(state.status).toBe("error");
	});

	it("shows a row that two pages hold once, in its first place with its newest data", () => {
		const state = pagedListState(
			query({
				data: {
					pages: [
						{ content: [{ id: "a", status: "QUEUED" }], page: 0, totalElements: 2, totalPages: 2 },
						{
							content: [
								{ id: "a", status: "RUNNING" },
								{ id: "b", status: "COMPLETED" },
							],
							page: 1,
							totalElements: 2,
							totalPages: 2,
						},
					],
					pageParams: [0, 1],
				},
			}),
			(row) => row.id,
			false,
		);

		expect(state).toMatchObject({
			rows: [
				{ id: "a", status: "RUNNING" },
				{ id: "b", status: "COMPLETED" },
			],
		});
	});
});

function list(workspaceSlug: string, filters: { status?: string[]; sort?: "NEWEST" | "OLDEST" }) {
	return listReviewsInfiniteOptions({ path: { workspaceSlug }, query: filters });
}

function provider(client: QueryClient) {
	return function Provider({ children }: { children: ReactNode }) {
		return createElement(QueryClientProvider, { client }, children);
	};
}

function rule(client: QueryClient, now: ReturnType<typeof list>) {
	return renderHook(() => useEarlierRows(now.queryKey), { wrapper: provider(client) }).result
		.current;
}

function noNextPage() {
	return null;
}

describe("useEarlierRows", () => {
	const page = { content: [{ id: "a" }] };
	const rows = { pages: [page], pageParams: [0] };

	it("keeps the rows while a filter of the same list changes", () => {
		const keep = rule(new QueryClient(), list("acme", { status: ["FAILED"] }));
		expect(keep(rows, list("acme", {}))).toBe(rows);
	});

	it("keeps no rows of another workspace or of another order", () => {
		const keep = rule(new QueryClient(), list("acme", { sort: "NEWEST" }));
		expect(keep(rows, list("tutors", { sort: "NEWEST" }))).toBeUndefined();
		expect(keep(rows, list("acme", { sort: "OLDEST" }))).toBeUndefined();
		expect(keep(rows, list("acme", {}))).toBeUndefined();
	});

	it("keeps no empty list, whose empty state would speak about the new filters", () => {
		const keep = rule(new QueryClient(), list("acme", {}));
		expect(keep({ pages: [{ content: [] }], pageParams: [0] }, list("acme", {}))).toBeUndefined();
	});

	it("does not bring the earlier rows back when a refused read starts again", async () => {
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const second = deferred<typeof page>();
		const read = vi
			.fn<() => Promise<typeof page>>()
			.mockResolvedValueOnce(page)
			.mockRejectedValueOnce(new Error("refused"))
			.mockReturnValueOnce(second.promise);
		const { result, rerender } = renderHook(
			(filters: Parameters<typeof list>[1]) => {
				const { queryKey } = list("acme", filters);
				return useInfiniteQuery({
					queryKey,
					queryFn: read,
					initialPageParam: 0,
					getNextPageParam: noNextPage,
					placeholderData: useEarlierRows(queryKey),
				});
			},
			{ wrapper: provider(client), initialProps: {} },
		);
		await waitFor(() => expect(result.current.isSuccess).toBe(true));

		rerender({ status: ["FAILED"] });
		expect(result.current.isPlaceholderData).toBe(true);
		await waitFor(() => expect(result.current.isError).toBe(true));

		const again = result.current.refetch();
		await waitFor(() => expect(result.current.isFetching).toBe(true));
		expect(result.current.data).toBeUndefined();

		second.resolve(page);
		await again;
	});
});
