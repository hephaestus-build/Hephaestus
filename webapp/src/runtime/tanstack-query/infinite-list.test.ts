import { describe, expect, it, vi } from "vitest";

import { type InfiniteQueryLike, pagedListState } from "./infinite-list";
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
