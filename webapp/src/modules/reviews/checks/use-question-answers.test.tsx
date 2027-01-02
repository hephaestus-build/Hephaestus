import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { assert, expect, it } from "vitest";

import type { QuestionCheck } from "@/api/types.gen";
import { reviewItem } from "@/mocks/fixtures/review-items";
import { server } from "@/mocks/server";
import { toWire } from "@/test/to-wire";

import { useQuestionAnswers } from "./use-question-answers";

const CHECK: QuestionCheck = {
	id: "check-1",
	reviewId: "review-1",
	work: reviewItem,
	question: "Is the change tested?",
	status: "ANSWERED",
	answer: "Yes",
	occurredAt: new Date("2026-12-30T10:00:00Z"),
	reviewedAt: new Date("2026-12-30T10:00:00Z"),
};

it("reads on with the same filters after a page without an answer", async () => {
	const asked: string[] = [];
	const pages = [{ content: [], nextCursor: "next" }, { content: [toWire(CHECK)] }];
	server.use(
		http.get("*/workspaces/aet/reviews/questions/7/checks", ({ request }) => {
			asked.push(new URL(request.url).search);
			return HttpResponse.json(pages[asked.length - 1]);
		}),
	);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result } = renderHook(
		() =>
			useQuestionAnswers({
				workspaceSlug: "aet",
				questionId: 7,
				work: "MINE",
				parentItemId: 12,
				days: 30,
			}),
		{
			wrapper: ({ children }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	await waitFor(() => expect(result.current).toMatchObject({ rows: [], hasMore: true }));
	const { current } = result;
	assert(current.status === "ready");
	act(() => current.onLoadMore());
	await waitFor(() =>
		expect(result.current).toMatchObject({ rows: [{ id: CHECK.id }], hasMore: false }),
	);
	expect(asked).toStrictEqual([
		"?work=MINE&parentItemId=12&days=30&size=20",
		"?work=MINE&parentItemId=12&days=30&size=20&cursor=next",
	]);
});
