import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { expect, it } from "vitest";

import { getOwnReviewQueryKey } from "@/api/@tanstack/react-query.gen";
import { server } from "@/mocks/server";
import { openProfileReviewDetail } from "@/stories/profile-reviews-story-mock-data";

import { usePracticeProfileReviews } from "./use-practice-profile-reviews";

it.each([401, 403, 404, 409, 428])(
	"clears a cached profile review after the first HTTP %s refusal",
	async (status) => {
		const client = new QueryClient({ defaultOptions: { queries: { retryDelay: 0 } } });
		const reviewId = openProfileReviewDetail.review.id;
		const key = getOwnReviewQueryKey({ path: { workspaceSlug: "demo", reviewId } });
		client.setQueryData(key, openProfileReviewDetail);
		let requests = 0;
		server.use(
			http.get("*/workspaces/demo/practice-profile/reviews/:reviewId", () => {
				requests += 1;
				return HttpResponse.json({ status }, { status });
			}),
		);
		const { result, unmount } = renderHook(
			() => usePracticeProfileReviews({ workspaceSlug: "demo", listOpen: false, reviewId }),
			{
				wrapper: ({ children }: { children: ReactNode }) => (
					<QueryClientProvider client={client}>{children}</QueryClientProvider>
				),
			},
		);
		try {
			await waitFor(() => expect(result.current.open.status).toBe("error"));
			expect(client.getQueryData(key)).toBeUndefined();
			expect(client.getQueryState(key)?.status).toBe("error");
			expect(requests).toBe(1);
		} finally {
			unmount();
			client.clear();
		}
	},
);
