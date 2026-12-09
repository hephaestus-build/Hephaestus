import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it } from "vitest";

import type { FeedbackReceipt } from "@tumaet/hephaestus-sdk/generated/types.gen";
import type { Wire } from "@/lib/dates";
import { server } from "@/mocks/server";
import { useProductFeedbackSharing, useSubmitProductFeedback } from "./use-product-feedback";

const RECEIPT = {
	id: "a1a1a1a1-0000-0000-0000-000000000001",
	route: "ADMINS",
	state: "SAVED_FOR_ADMINS",
} satisfies Wire<FeedbackReceipt>;

function setup() {
	const client = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	return {
		client,
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	};
}

afterEach(cleanup);

describe("product feedback wire contract", () => {
	it("sends account feedback without a workspace or implicit page data", async () => {
		let received: unknown;
		server.use(
			http.post("*/product-feedback", async ({ request }) => {
				received = await request.json();
				return HttpResponse.json(RECEIPT);
			}),
		);
		const { wrapper } = setup();
		const { result } = renderHook(() => useSubmitProductFeedback(undefined), { wrapper });
		await act(async () => {
			await expect(
				result.current.submit({ kind: "BUG", message: "Cannot open reviews" }),
			).resolves.toBe(true);
		});
		expect(received).toStrictEqual({ kind: "BUG", message: "Cannot open reviews" });
	});

	it("keeps a failed submission actionable and does not automatically retry a POST", async () => {
		let requests = 0;
		server.use(
			http.post("*/workspaces/acme/product-feedback", () => {
				requests += 1;
				return HttpResponse.json({ status: 429 }, { status: 429 });
			}),
		);
		const { wrapper } = setup();
		const { result } = renderHook(() => useSubmitProductFeedback("acme"), { wrapper });
		await act(async () => {
			await expect(result.current.submit({ kind: "FEEDBACK", message: "A draft" })).resolves.toBe(
				false,
			);
		});
		await waitFor(() => expect(result.current.error).toContain("Wait a minute"));
		expect(requests).toBe(1);
	});

	it("sends one request when feedback is submitted twice at once", async () => {
		let requests = 0;
		server.use(
			http.post("*/product-feedback", () => {
				requests += 1;
				return HttpResponse.json(RECEIPT);
			}),
		);
		const { wrapper } = setup();
		const { result } = renderHook(() => useSubmitProductFeedback(undefined), { wrapper });
		await act(async () => {
			const first = result.current.submit({ kind: "FEEDBACK", message: "One submission" });
			await expect(result.current.submit({ kind: "FEEDBACK", message: "Duplicate" })).resolves.toBe(
				false,
			);
			await expect(first).resolves.toBe(true);
		});
		expect(requests).toBe(1);
	});
});

it("reports a failed destination read, which the composer treats as private", async () => {
	server.use(
		http.get("*/product-feedback/sharing", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
	);
	const { wrapper } = setup();
	const { result } = renderHook(() => useProductFeedbackSharing(true), { wrapper });
	await waitFor(() => expect(result.current.sharing.status).toBe("error"));
});

it("offers the public box from an earlier tick, and clear when there is none", async () => {
	server.use(
		http.get("*/product-feedback/sharing", () =>
			HttpResponse.json({
				filesToGitHub: true,
				publicRepository: "acme/app",
				mention: false,
			}),
		),
	);
	const { wrapper } = setup();
	const { result } = renderHook(() => useProductFeedbackSharing(true), { wrapper });
	await waitFor(() =>
		expect(result.current.sharing).toStrictEqual({ status: "public", remembered: false }),
	);
});

it("shows the server's daily limit and keeps the report draft actionable", async () => {
	server.use(
		http.post("*/product-feedback", () =>
			HttpResponse.json(
				{
					status: 429,
					detail: "You can send up to 5 reports per day. Try again tomorrow (UTC).",
				},
				{ status: 429 },
			),
		),
	);
	const { wrapper } = setup();
	const { result } = renderHook(() => useSubmitProductFeedback(undefined), { wrapper });
	await act(async () => {
		await result.current.submit({ kind: "FEEDBACK", message: "Another report" });
	});
	await waitFor(() => expect(result.current.error).toContain("tomorrow (UTC)"));
	expect(result.current.error).toContain("Your draft is still here.");
});

it("treats a lost response as unconfirmed delivery instead of encouraging a duplicate report", async () => {
	server.use(http.post("*/product-feedback", () => HttpResponse.error()));
	const { wrapper } = setup();
	const { result } = renderHook(() => useSubmitProductFeedback(undefined), { wrapper });
	await act(async () => {
		await result.current.submit({ kind: "FEEDBACK", message: "A report" });
	});
	await waitFor(() => expect(result.current.error).toContain("could not confirm receipt"));
	expect(result.current.error).toContain("Check Your reports before trying again.");
});
