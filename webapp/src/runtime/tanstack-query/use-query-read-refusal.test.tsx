import { hashKey, QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook } from "@testing-library/react";
import { expect, it } from "vitest";
import { useQueryReadRefusal } from "./use-query-read-refusal";

it("clears a refused reader's copy when another read has the same generated key", () => {
	const client = new QueryClient();
	const queryKey = ["review", "42"];
	client.setQueryData(queryKey, "Earlier review");
	const copy = client.getQueryCache().build(client, {
		queryKey,
		queryKeyHashFn: (key) => hashKey([key, "reader", "follow-up"]),
	});
	const error = Object.assign(new Error("Forbidden"), { status: 403 });
	copy.setState({ data: "Later review", status: "error", error });
	renderHook(() => useQueryReadRefusal(queryKey, true, error), {
		wrapper: ({ children }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	expect(copy.state.data).toBeUndefined();
	expect(copy.state.error).toBe(error);
	expect(client.getQueryData(queryKey)).toBe("Earlier review");
});
