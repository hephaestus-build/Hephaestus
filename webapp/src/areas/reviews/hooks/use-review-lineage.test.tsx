import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { expect, it } from "vitest";

import { server } from "@/mocks/server";

import { useReviewLineage } from "./use-review-lineage";

it("shows no chain where the server lists no trace, and a failure where the reader has no access", async () => {
	// The server answers each review with the status that its id names.
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	server.use(
		http.get("*/workspaces/demo/practices/reviews/lineage", ({ request }) => {
			const status = Number(new URL(request.url).searchParams.get("reviewId"));
			return HttpResponse.json({ status }, { status });
		}),
	);
	const { result, rerender, unmount } = renderHook(
		({ reviewId }) => useReviewLineage("demo", { kind: "REVIEW", reviewId }),
		{
			initialProps: { reviewId: "403" },
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	await waitFor(() => expect(result.current?.status).toBe("error"));
	rerender({ reviewId: "404" });
	await waitFor(() => expect(result.current).toBeUndefined());
	unmount();
	client.clear();
});
