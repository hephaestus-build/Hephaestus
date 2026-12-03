import { noop, QueryClient, QueryObserver, queryOptions, useQuery } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import { deferred } from "@/test/async";

import { createReadQueryCache } from "./read-failure";

const firstKey = ["workspace", "first"];
const secondKey = ["workspace", "second"];

function failedRead(error = new Error("The service is starting.")) {
	const answer = deferred<string>();
	const queryFn = vi.fn(async () => answer.promise).mockRejectedValueOnce(error);
	const options = queryOptions({ queryKey: firstKey, queryFn, retryOnMount: false });
	const client = new QueryClient({
		queryCache: createReadQueryCache(),
		defaultOptions: { queries: { retry: false } },
	});
	return { answer, client, error, options, queryFn };
}

describe("a failed first read", () => {
	it("keeps the error during an explicit refetch and clears it on success", async () => {
		const { answer, client, error, options } = failedRead();
		await expect(client.query(options)).rejects.toBe(error);
		const observer = new QueryObserver(client, options);
		const unsubscribe = observer.subscribe(noop);
		const retry = observer.refetch();
		try {
			expect(observer.getCurrentResult()).toMatchObject({
				isError: true,
				isFetching: true,
				isLoading: false,
				error,
			});
		} finally {
			answer.resolve("Ready");
			await retry;
			unsubscribe();
		}
		expect(client.getQueryState(firstKey)).toMatchObject({
			status: "success",
			fetchStatus: "idle",
			error: null,
			data: "Ready",
		});
	});

	it("keeps the error during invalidation and shows the new error after a second failure", async () => {
		const { answer, client, error, options } = failedRead();
		await expect(client.query(options)).rejects.toBe(error);
		const observer = new QueryObserver(client, options);
		const unsubscribe = observer.subscribe(noop);
		const next = new Error("The service is busy.");
		const retry = client.invalidateQueries({ queryKey: firstKey, exact: true });
		try {
			expect(client.getQueryState(firstKey)).toMatchObject({
				status: "error",
				fetchStatus: "fetching",
				error,
			});
		} finally {
			answer.reject(next);
			await retry;
			unsubscribe();
		}
		expect(client.getQueryState(firstKey)).toMatchObject({
			status: "error",
			fetchStatus: "idle",
			error: next,
		});
	});

	it("keeps a refusal while a background refetch runs", async () => {
		const { answer, client, error, options } = failedRead(
			Object.assign(new Error("Access refused."), { status: 403 }),
		);
		await expect(client.query(options)).rejects.toBe(error);
		const retry = client.refetchQueries({ queryKey: firstKey, exact: true });
		try {
			expect(client.getQueryState(firstKey)).toMatchObject({
				status: "error",
				fetchStatus: "fetching",
				error,
			});
		} finally {
			answer.resolve("Ready");
			await retry;
		}
	});

	it("keeps the error with its query when the observer changes keys", async () => {
		const { answer, client, error, options, queryFn } = failedRead();
		await expect(client.query(options)).rejects.toBe(error);
		const observer = new QueryObserver(client, options);
		const unsubscribe = observer.subscribe(noop);
		const retry = observer.refetch();
		observer.setOptions({ queryKey: secondKey, queryFn });
		try {
			expect(observer.getCurrentResult()).toMatchObject({
				isLoading: true,
				error: null,
			});
			expect(client.getQueryState(firstKey)).toMatchObject({
				status: "error",
				fetchStatus: "fetching",
				error,
			});
		} finally {
			answer.resolve("Ready");
			await retry;
			unsubscribe();
		}
	});

	it("shows the error once the observer subscribes after a remount", async () => {
		const { answer, client, error, options } = failedRead();
		await expect(client.query(options)).rejects.toBe(error);
		const rendersLoading = vi.fn<(loading: boolean) => void>();
		const { result } = renderHook(() => {
			const query = useQuery({ ...options, retryOnMount: true }, client);
			rendersLoading(query.isLoading);
			return query;
		});
		try {
			expect(rendersLoading).toHaveBeenNthCalledWith(1, true);
			await waitFor(() =>
				expect(result.current).toMatchObject({
					isError: true,
					isLoading: false,
					isFetching: true,
					error,
				}),
			);
			expect(rendersLoading.mock.calls.filter(([loading]) => loading)).toHaveLength(1);
		} finally {
			await act(async () => {
				answer.resolve("Ready");
			});
		}
	});
});
