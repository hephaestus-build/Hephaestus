import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import {
	getFeedbackModeRollupQueryKey,
	getPracticeSettingsQueryKey,
	listPracticeGroupsQueryKey,
	listPracticesQueryKey,
	listAdminPracticePagesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { PracticeSettings } from "@/api/types.gen";
import { practiceSettings } from "@/areas/practices/admin/practices/review/fixtures";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { usePracticeSettingsMutation } from "./use-practice-settings";

const workspaceSlug = "acme";
const path = { workspaceSlug };
const queryKey = getPracticeSettingsQueryKey({ path });
const settings = practiceSettings({ etag: '"v1"' });

function renderMutation() {
	const client = new QueryClient({
		defaultOptions: { mutations: { retry: false }, queries: { retry: false } },
	});
	client.setQueryData(queryKey, settings);
	const { result } = renderHook(() => usePracticeSettingsMutation(workspaceSlug), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	const savedMode = () => client.getQueryData<PracticeSettings>(queryKey)?.defaultFeedbackMode;
	return { client, result, savedMode };
}

function turnOff(result: ReturnType<typeof renderMutation>["result"]) {
	act(() => {
		result.current.mutate({ path, body: { defaultFeedbackMode: "OFF" } });
	});
}

describe("usePracticeSettingsMutation", () => {
	it("sends the ETag of its own settings and keeps the saved mode until success", async () => {
		const { result, savedMode } = renderMutation();
		const response = deferred();
		let ifMatch: string | null = null;
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practice-settings", async ({ request }) => {
				ifMatch = request.headers.get("If-Match");
				await response.promise;
				return HttpResponse.json({ ...settings, etag: '"v2"', defaultFeedbackMode: "OFF" });
			}),
		);

		turnOff(result);

		try {
			await waitFor(() => expect(ifMatch).toBe('"v1"'));
			expect(savedMode()).toBe("AUTOMATIC");
		} finally {
			response.resolve();
		}
		await waitFor(() => expect(result.current.isSuccess).toBe(true));
		expect(savedMode()).toBe("OFF");
	});

	it.each([412, 500])("keeps the saved mode and reads it again after a %i", async (status) => {
		const { client, result, savedMode } = renderMutation();
		const invalidate = vi.spyOn(client, "invalidateQueries");
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practice-settings", () =>
				HttpResponse.json({ status, title: "Refused" }, { status }),
			),
		);

		turnOff(result);
		await waitFor(() => expect(result.current.isError).toBe(true));

		expect(savedMode()).toBe("AUTOMATIC");
		await waitFor(() => expect(invalidate).toHaveBeenCalledWith({ queryKey }));
	});

	it("has every list that shows an inherited mode read it again after a save", async () => {
		const { client, result } = renderMutation();
		const invalidate = vi.spyOn(client, "invalidateQueries");
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practice-settings", () =>
				HttpResponse.json({ ...settings, defaultFeedbackMode: "OFF" }),
			),
		);

		turnOff(result);
		await waitFor(() => expect(result.current.isSuccess).toBe(true));

		for (const inherited of [
			getFeedbackModeRollupQueryKey({ path }),
			listPracticesQueryKey({ path }),
			listAdminPracticePagesQueryKey({ path }),
			listPracticeGroupsQueryKey({ path }),
		]) {
			expect(invalidate).toHaveBeenCalledWith({ queryKey: inherited });
		}
	});
});

it("sends the saved tag with the next queued mode", async () => {
	const { result, savedMode } = renderMutation();
	const tags: (string | null)[] = [];
	server.use(
		http.patch("*/workspaces/:workspaceSlug/practice-settings", ({ request }) => {
			tags.push(request.headers.get("If-Match"));
			return HttpResponse.json({
				...settings,
				etag: `"v${tags.length + 1}"`,
				defaultFeedbackMode: ["OFF", "AUTOMATIC"].at(tags.length - 1),
			});
		}),
	);
	turnOff(result);
	act(() => {
		result.current.mutate({ path, body: { defaultFeedbackMode: "AUTOMATIC" } });
	});
	await waitFor(() => expect(result.current.isSuccess).toBe(true));
	expect(tags).toStrictEqual(['"v1"', '"v2"']);
	expect(savedMode()).toBe("AUTOMATIC");
});
