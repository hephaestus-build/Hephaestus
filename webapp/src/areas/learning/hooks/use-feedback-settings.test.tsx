import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import { getFeedbackSettingsQueryKey } from "@/api/@tanstack/react-query.gen";
import type { FeedbackSettings } from "@/api/types.gen";
import { feedbackSettings } from "@/areas/learning/catalog/adoption/admin/review/fixtures";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { useFeedbackSettingsMutation } from "./use-feedback-settings";

const workspaceSlug = "acme";
const path = { workspaceSlug };
const queryKey = getFeedbackSettingsQueryKey({ path });
const settings = feedbackSettings({ etag: '"v1"' });

function renderMutation() {
	const client = new QueryClient({
		defaultOptions: { mutations: { retry: false }, queries: { retry: false } },
	});
	client.setQueryData(queryKey, settings);
	const { result } = renderHook(() => useFeedbackSettingsMutation(workspaceSlug), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	const savedStatus = () => client.getQueryData<FeedbackSettings>(queryKey)?.deliveryStatus;
	return { client, result, savedStatus };
}

function send(
	result: ReturnType<typeof renderMutation>["result"],
	deliveryStatus: FeedbackSettings["deliveryStatus"],
) {
	act(() => {
		result.current.mutate({ path, body: { deliveryStatus } });
	});
}

describe("useFeedbackSettingsMutation", () => {
	it("sends the ETag of its own settings and keeps the saved status until success", async () => {
		const { result, savedStatus } = renderMutation();
		const response = deferred();
		let ifMatch: string | null = null;
		server.use(
			http.patch("*/workspaces/:workspaceSlug/feedback-settings", async ({ request }) => {
				ifMatch = request.headers.get("If-Match");
				await response.promise;
				return HttpResponse.json({ etag: '"v2"', deliveryStatus: "PAUSED" });
			}),
		);

		send(result, "PAUSED");

		try {
			await waitFor(() => expect(ifMatch).toBe('"v1"'));
			expect(savedStatus()).toBe("ACTIVE");
		} finally {
			response.resolve();
		}
		await waitFor(() => expect(result.current.isSuccess).toBe(true));
		expect(savedStatus()).toBe("PAUSED");
	});

	it.each([412, 500])("keeps the saved status and reads it again after a %i", async (status) => {
		const { client, result, savedStatus } = renderMutation();
		const invalidate = vi.spyOn(client, "invalidateQueries");
		server.use(
			http.patch("*/workspaces/:workspaceSlug/feedback-settings", () =>
				HttpResponse.json({ status, title: "Refused" }, { status }),
			),
		);

		send(result, "PAUSED");
		await waitFor(() => expect(result.current.isError).toBe(true));

		expect(savedStatus()).toBe("ACTIVE");
		await waitFor(() => expect(invalidate).toHaveBeenCalledWith({ queryKey }));
	});

	it("sends a second change only after the first one is answered, with the new ETag", async () => {
		const { result } = renderMutation();
		const tags: (string | null)[] = [];
		const first = deferred();
		server.use(
			http.patch("*/workspaces/:workspaceSlug/feedback-settings", async ({ request }) => {
				tags.push(request.headers.get("If-Match"));
				await first.promise;
				return HttpResponse.json({ etag: '"v2"', deliveryStatus: "PAUSED" });
			}),
		);

		send(result, "PAUSED");
		send(result, "ACTIVE");
		await waitFor(() => expect(tags).toStrictEqual(['"v1"']));
		first.resolve();
		await waitFor(() => expect(tags).toStrictEqual(['"v1"', '"v2"']));
	});
});
