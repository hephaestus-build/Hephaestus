import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import {
	getMemberOnboardingQueryKey,
	getPracticeReviewSettingsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { PracticeReviewSettings } from "@/api/types.gen";
import { reviewSettings } from "@/areas/practices/admin/practices/review/fixtures";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { usePracticeReviewSettingsMutation } from "./use-practice-review-settings";

const workspaceSlug = "acme";
const queryKey = getPracticeReviewSettingsQueryKey({ path: { workspaceSlug } });
const settings = reviewSettings({ etag: '"v1"', cooldownMinutes: 30 });

function createClient() {
	return new QueryClient({
		defaultOptions: { mutations: { retry: false }, queries: { retry: false } },
	});
}

function wrapper(client: QueryClient) {
	return function QueryWrapper({ children }: { children: ReactNode }) {
		return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
	};
}

function renderMutation(client: QueryClient) {
	return renderHook(
		() =>
			usePracticeReviewSettingsMutation(workspaceSlug, {
				success: "Updated",
				error: "Failed",
				changedElsewhere: "Changed elsewhere",
			}),
		{ wrapper: wrapper(client) },
	);
}

function waitLonger(result: ReturnType<typeof renderMutation>["result"]) {
	act(() => {
		result.current.mutate({
			path: { workspaceSlug },
			body: { cooldownMinutes: 60 },
		});
	});
}

describe("usePracticeReviewSettingsMutation", () => {
	it("sends the cached ETag and keeps the saved time before the answer", async () => {
		const client = createClient();
		client.setQueryData(queryKey, settings);
		const response = deferred();
		let ifMatch: string | null = null;
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practices/review-settings", async ({ request }) => {
				ifMatch = request.headers.get("If-Match");
				await response.promise;
				return HttpResponse.json({ ...settings, etag: '"v2"', cooldownMinutes: 60 });
			}),
		);
		const { result } = renderMutation(client);

		waitLonger(result);

		try {
			await waitFor(() => expect(ifMatch).toBe('"v1"'));
			expect(client.getQueryData<PracticeReviewSettings>(queryKey)?.cooldownMinutes).toBe(30);
		} finally {
			response.resolve();
		}
		await waitFor(() => expect(result.current.isSuccess).toBe(true));
		expect(client.getQueryData<PracticeReviewSettings>(queryKey)?.cooldownMinutes).toBe(60);
	});

	it("puts the saved time back when the update fails", async () => {
		const client = createClient();
		client.setQueryData(queryKey, settings);
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practices/review-settings", () =>
				HttpResponse.json({ status: 500, title: "Failed" }, { status: 500 }),
			),
		);
		const { result } = renderMutation(client);

		waitLonger(result);
		await waitFor(() => expect(result.current.isError).toBe(true));

		expect(client.getQueryData<PracticeReviewSettings>(queryKey)?.cooldownMinutes).toBe(30);
	});

	it("reloads the current settings after a stale ETag", async () => {
		const client = createClient();
		client.setQueryData(queryKey, settings);
		const invalidate = vi.spyOn(client, "invalidateQueries");
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practices/review-settings", () =>
				HttpResponse.json({ status: 412, title: "Stale" }, { status: 412 }),
			),
		);
		const { result } = renderMutation(client);

		waitLonger(result);
		await waitFor(() => expect(result.current.isError).toBe(true));

		expect(client.getQueryData<PracticeReviewSettings>(queryKey)?.cooldownMinutes).toBe(30);
		expect(invalidate).toHaveBeenCalledWith({ queryKey });
	});

	it("has Get started read the workspace setup again after a saved review scope", async () => {
		const client = createClient();
		client.setQueryData(queryKey, settings);
		const invalidate = vi.spyOn(client, "invalidateQueries");
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practices/review-settings", () =>
				HttpResponse.json(settings),
			),
		);
		const { result } = renderMutation(client);

		act(() => {
			result.current.mutate({
				path: { workspaceSlug },
				body: {
					reviewScope: {
						people: "ALL",
						repositories: "SELECTED",
						accountIds: [],
						selectedRepositories: [],
					},
				},
			});
		});
		await waitFor(() => expect(result.current.isSuccess).toBe(true));

		expect(invalidate).toHaveBeenCalledWith({
			queryKey: getMemberOnboardingQueryKey({ path: { workspaceSlug } }),
		});
	});

	it.each([
		{ status: 200, expected: { cooldownMinutes: 15, etag: '"v3"' } },
		{ status: 412, expected: { cooldownMinutes: 60, etag: '"v2"' } },
	])(
		"uses the last saved tag and keeps the last success after a queued $status",
		async ({ status, expected }) => {
			const tags: (string | null)[] = [];
			const client = createClient();
			client.setQueryData(queryKey, settings);
			let requests = 0;
			const first = deferred();
			server.use(
				http.patch(
					"*/workspaces/:workspaceSlug/practices/review-settings",
					async ({ request }) => {
						tags.push(request.headers.get("If-Match"));
						requests += 1;
						await first.promise;
						return HttpResponse.json({ ...settings, etag: '"v2"', cooldownMinutes: 60 });
					},
					{ once: true },
				),
				http.patch("*/workspaces/:workspaceSlug/practices/review-settings", ({ request }) => {
					tags.push(request.headers.get("If-Match"));
					requests += 1;

					return HttpResponse.json(
						{ ...settings, etag: '"v3"', cooldownMinutes: 15, status },
						{ status },
					);
				}),
			);
			const { result } = renderMutation(client);

			waitLonger(result);
			act(() => {
				result.current.mutate({
					path: { workspaceSlug },
					body: { cooldownMinutes: 15 },
				});
			});
			await waitFor(() => expect(requests).toBe(1));
			first.resolve();
			await waitFor(() => expect(result.current.isPending).toBe(false));
			expect(tags).toStrictEqual(['"v1"', '"v2"']);
			expect(client.getQueryData(queryKey)).toMatchObject(expected);
		},
	);
});
