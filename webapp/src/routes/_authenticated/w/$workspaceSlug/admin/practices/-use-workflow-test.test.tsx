import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { it, expect } from "vitest";
import { getPracticeQueryKey } from "@/api/@tanstack/react-query.gen";
import { server } from "@/mocks/server";
import { useWorkflowTest } from "./-use-workflow-test";

const key = (workspaceSlug: string) =>
	getPracticeQueryKey({ path: { workspaceSlug, practiceSlug: "review" } });

it("retries the same test with its key, reads its result and refreshes the practice only in this workspace", async () => {
	const client = new QueryClient({
		defaultOptions: { mutations: { retry: false }, queries: { retry: false } },
	});
	for (const slug of ["acme", "other"]) {
		client.setQueryData(key(slug), {});
	}
	const calls: { key: string | null; body: unknown }[] = [];
	const itemUrl = "https://github.com/example/project/pull/42";
	const trial = {
		id: "own",
		status: "RUNNING",
		practiceVersionId: "12",
		practiceVersionNumber: 2,
		practiceSlug: "review",
		currentVersion: false,
		practiceState: "ACTIVE",
		itemId: "25",
		createdAt: "2026-10-01T10:00:00Z",
		outcomeRemoved: false,
	};
	const replies = [
		HttpResponse.json({ status: 503, detail: "Try again." }, { status: 503 }),
		HttpResponse.json(trial, { status: 202 }),
		HttpResponse.json(trial, { status: 202 }),
		HttpResponse.json(trial, { status: 202 }),
	];
	server.use(
		http.post("*/workspaces/acme/practice-trials", async ({ request }) => {
			calls.push({ key: request.headers.get("Idempotency-Key"), body: await request.json() });
			return replies.shift();
		}),
		http.get("*/workspaces/acme/practice-trials/own", () =>
			HttpResponse.json({
				...trial,
				status: "COMPLETE",
				outcome: {
					outcome: "MET",
					summary: "It gives a reason.",
					explanation: "It explains why.",
					problems: [],
					citations: [],
				},
			}),
		),
	);
	const { result } = renderHook(() => useWorkflowTest("acme", "review", "12"), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	act(() => result.current.onStart(itemUrl));
	await waitFor(() => expect(result.current.refusal).toBe("Try again."));
	act(() => result.current.onStart(itemUrl));
	await waitFor(() =>
		expect(result.current.result).toMatchObject({
			status: "ready",
			trial: { outcome: { summary: "It gives a reason." } },
		}),
	);
	expect(calls).toHaveLength(2);
	expect(calls[0]?.key).toBeTypeOf("string");
	expect(calls[0]?.body).toStrictEqual({
		practiceSlug: "review",
		practiceVersionId: "12",
		itemUrl,
	});
	expect(calls[1]).toStrictEqual(calls[0]);
	await waitFor(() => expect(client.getQueryState(key("acme"))?.isInvalidated).toBe(true));
	expect(client.getQueryState(key("other"))?.isInvalidated).toBe(false);
	act(() => result.current.onStart(itemUrl));
	await waitFor(() => expect(calls).toHaveLength(3));
	expect(calls[2]?.key).not.toBe(calls[0]?.key);
	act(() => result.current.onStart({ itemId: "25" }));
	await waitFor(() => expect(calls).toHaveLength(4));
	expect(calls[3]?.body).toStrictEqual({
		practiceSlug: "review",
		practiceVersionId: "12",
		itemId: "25",
	});
	expect(calls[3]?.key).not.toBe(calls[2]?.key);
});

it("refreshes the saved version when a test that was already running finishes", async () => {
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	client.setQueryData(key("acme"), {});
	let testStatus = "RUNNING";
	server.use(
		http.get("*/workspaces/acme/practice-trials/running", () =>
			HttpResponse.json({
				id: "running",
				status: testStatus,
				practiceVersionId: "12",
				practiceVersionNumber: 2,
				practiceSlug: "review",
				currentVersion: false,
				practiceState: "ACTIVE",
				itemId: "25",
				createdAt: "2026-10-01T10:00:00Z",
				outcomeRemoved: false,
			}),
		),
	);
	const { result } = renderHook(() => useWorkflowTest("acme", "review", "12", "running"), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	await waitFor(() =>
		expect(result.current.result).toMatchObject({ status: "ready", trial: { status: "RUNNING" } }),
	);
	expect(client.getQueryState(key("acme"))?.isInvalidated).toBe(false);
	testStatus = "COMPLETE";
	await act(async () => client.refetchQueries({ type: "active" }));
	await waitFor(() => expect(client.getQueryState(key("acme"))?.isInvalidated).toBe(true));
});
