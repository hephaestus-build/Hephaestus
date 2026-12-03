import { QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { afterEach, expect, it } from "vitest";

import { currentUser } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { testQueryClient } from "@/test/router-harness";

import { useConfirmAccess } from "./use-confirm-access";

afterEach(cleanup);

it("reads again only the sign-in options that failed, and stays retrying until they settle", async () => {
	const reads = { providers: 0, user: 0 };
	const held = deferred();
	const providers = {
		hold: Promise.resolve(),
		answer: () => HttpResponse.json({ status: 503 }, { status: 503 }),
	};
	server.use(
		http.get("*/identity-providers", async () => {
			reads.providers += 1;
			await providers.hold;
			return providers.answer();
		}),
		http.get("*/user", () => {
			reads.user += 1;
			return HttpResponse.json(currentUser);
		}),
	);
	const client = testQueryClient();
	const { result } = renderHook(() => useConfirmAccess(true), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	await waitFor(() => expect(result.current.error).toBe(true));
	const userReads = reads.user;

	providers.hold = held.promise;
	providers.answer = () => HttpResponse.json([]);
	act(() => {
		result.current.retry();
	});
	await waitFor(() => expect(result.current.retrying).toBe(true));
	expect(result.current.error).toBe(true);
	act(() => {
		result.current.retry();
	});
	expect(reads.providers).toBe(2);

	await act(async () => {
		held.resolve();
	});
	await waitFor(() => expect(result.current.error).toBe(false));
	expect(result.current.retrying).toBe(false);
	expect(reads.user).toBe(userReads);
});
