import { QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { afterEach, assert, expect, it } from "vitest";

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
	await waitFor(() => expect(result.current.state.status).toBe("error"));
	const userReads = reads.user;

	providers.hold = held.promise;
	providers.answer = () => HttpResponse.json([]);
	act(() => {
		const { state } = result.current;
		assert(state.status === "error");
		state.onRetry();
	});
	await waitFor(() =>
		expect(result.current.state).toMatchObject({ status: "error", pending: true }),
	);
	expect(result.current.state.status).toBe("error");
	act(() => {
		const { state } = result.current;
		assert(state.status === "error");
		state.onRetry();
	});
	expect(reads.providers).toBe(2);

	await act(async () => {
		held.resolve();
	});
	await waitFor(() =>
		expect(result.current.state).toStrictEqual({ status: "ready", providers: [] }),
	);
	expect(reads.user).toBe(userReads);
});

it("offers only the linked sign-in server even when another server has the same address", async () => {
	const provider = {
		providerType: "GITLAB",
		displayName: "GitLab",
		baseUrl: "https://gitlab.lrz.de",
		use: "SIGN_IN",
	};
	server.use(
		http.get("*/identity-providers", () =>
			HttpResponse.json([
				{ ...provider, serverId: 12, registrationId: "linked" },
				{ ...provider, serverId: 13, registrationId: "another" },
				{ ...provider, serverId: 12, registrationId: "workspace", use: "LINK_ONLY" },
				{ ...provider, registrationId: "unknown" },
			]),
		),
		http.get("*/user", () => HttpResponse.json(currentUser)),
	);
	const client = testQueryClient();
	const { result } = renderHook(() => useConfirmAccess(true), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	await waitFor(() => expect(result.current.state.status).toBe("ready"));
	const { state } = result.current;
	assert(state.status === "ready");
	expect(state.providers.map(({ registrationId }) => registrationId)).toStrictEqual(["linked"]);
});
