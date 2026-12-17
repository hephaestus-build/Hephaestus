/* oxlint-disable no-restricted-properties -- Fixtures follow the fake session clock. */
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { StrictMode, type ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { getCurrentUserQueryKey } from "@/api/@tanstack/react-query.gen";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { currentUserQueryOptions, registerTabUnmount } from "./guard";
import * as sessionRefresh from "./session-refresh";
import { SESSION_COOLDOWN_MS } from "./session-refresh";
import { useSessionKeepAlive } from "./use-session-keep-alive";

function userPayload(expiresInSec: number) {
	return {
		id: 1,
		displayName: "Active Annie",
		appRole: "USER",
		status: "ACTIVE",
		linkedProviders: [],
		roles: [],
		accessTokenExpiresAt: Math.floor(Date.now() / 1000) + expiresInSec,
	};
}

beforeEach(() => {
	window.localStorage.clear();
	vi.useFakeTimers({ toFake: ["Date", "setTimeout", "clearTimeout"] });
	vi.setSystemTime(new Date("2026-09-07T12:00:00Z"));
});
afterEach(() => {
	vi.unstubAllGlobals();
	vi.useRealTimers();
	vi.restoreAllMocks();
});

async function advance(ms: number) {
	await act(async () => vi.advanceTimersByTimeAsync(ms));
}

function mountSession(expiresInSec = 61) {
	let refreshCalls = 0;
	let userCalls = 0;
	server.use(
		http.get("*/user", () => {
			userCalls += 1;
			return HttpResponse.json(userPayload(refreshCalls < 2 ? expiresInSec : 3600));
		}),
		http.post("*/auth/refresh", () => {
			refreshCalls += 1;
			return new HttpResponse(null, { status: 204 });
		}),
	);
	const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	queryClient.setQueryData(getCurrentUserQueryKey(), userPayload(expiresInSec));
	const { unmount } = renderHook(() => useSessionKeepAlive(), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<StrictMode>
				<QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
			</StrictMode>
		),
	});
	const closeApp = vi.fn(unmount);
	registerTabUnmount(queryClient, closeApp);
	return {
		queryClient,
		refreshCalls: () => refreshCalls,
		userCalls: () => userCalls,
		unmount,
		closeApp,
	};
}

function stubNavigation() {
	const reload = vi.fn();
	const assign = vi.fn();
	vi.stubGlobal("location", {
		reload,
		assign,
		pathname: "/settings",
		search: "",
		origin: "http://localhost",
	});
	return { reload, assign };
}

describe("useSessionKeepAlive", () => {
	it("keeps the tab and its data when the same account renews", async () => {
		const { reload, assign } = stubNavigation();
		const { queryClient, closeApp } = mountSession();
		queryClient.setQueryData(["private"], "previous answer");
		const renewed = userPayload(3600);
		server.use(http.get("*/user", () => HttpResponse.json(renewed)));
		await advance(1000);
		await act(async () =>
			vi.waitFor(() =>
				expect(queryClient.getQueryData(getCurrentUserQueryKey())).toMatchObject(renewed),
			),
		);
		expect(queryClient.getQueryData(["private"])).toBe("previous answer");
		expect(closeApp).not.toHaveBeenCalled();
		expect(assign).not.toHaveBeenCalled();
		expect(reload).not.toHaveBeenCalled();
	});

	it("reads the renewed account even while the previous identity request is pending", async () => {
		const { reload, assign } = stubNavigation();
		const { queryClient, refreshCalls, closeApp } = mountSession();
		const previous = deferred<Response>();
		const requested = vi.fn(async () => previous.promise);
		const first = userPayload(61);
		const second = { ...userPayload(3600), id: 2 };
		queryClient.setQueryData(["private"], "previous answer");
		server.use(http.get("*/user", requested));
		const options = currentUserQueryOptions();
		const read = queryClient.query({ ...options, staleTime: 0 });
		try {
			await act(async () => vi.waitFor(() => expect(requested).toHaveBeenCalledOnce()));
			server.use(http.get("*/user", () => HttpResponse.json(second)));
			await advance(1000);
			// A renewal that reused the pending read could not detect the switch yet.
			await act(async () => vi.waitFor(() => expect(reload).toHaveBeenCalledOnce()));
			expect(refreshCalls()).toBe(1);
			expect(closeApp).toHaveBeenCalledBefore(reload);
			expect(queryClient.getQueryData(["private"])).toBeUndefined();
			expect(assign).not.toHaveBeenCalled();
		} finally {
			previous.resolve(HttpResponse.json(first));
		}
		await read;
		expect(queryClient.getQueryData(options.queryKey)).toBeUndefined();
	});

	it("clears the tab and asks for sign-in when the identity is refused after renewal", async () => {
		const { reload, assign } = stubNavigation();
		const { queryClient, closeApp } = mountSession();
		queryClient.setQueryData(["private"], "previous answer");
		server.use(http.get("*/user", () => new HttpResponse(null, { status: 401 })));
		await advance(1000);
		await act(async () =>
			vi.waitFor(() =>
				expect(assign).toHaveBeenCalledWith("http://localhost/login?returnTo=%2Fsettings"),
			),
		);
		expect(queryClient.getQueryData(["private"])).toBeUndefined();
		expect(closeApp).toHaveBeenCalledBefore(assign);
		expect(reload).not.toHaveBeenCalled();
	});

	it("renews once on mount even when Strict Mode replays the effect", async () => {
		const session = mountSession();
		await advance(1000);
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(1)));
		await act(async () => vi.waitFor(() => expect(session.userCalls()).toBe(1)));
	});

	it("leaves a renewed session idle until activity resumes", async () => {
		const session = mountSession();
		await advance(1000);
		await act(async () => vi.waitFor(() => expect(session.userCalls()).toBe(1)));
		await advance(SESSION_COOLDOWN_MS + 1);
		expect(session.refreshCalls()).toBe(1);
		act(() => {
			window.dispatchEvent(new Event("pointerdown"));
		});
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(2)));
		await act(async () => vi.waitFor(() => expect(session.userCalls()).toBe(2)));
		await advance(5000);
		expect(session.refreshCalls()).toBe(2);
	});

	it("can renew after a transient failure without retrying an idle session", async () => {
		const settled = deferred();
		const refresh = sessionRefresh.refreshAccessToken;
		vi.spyOn(sessionRefresh, "refreshAccessToken").mockImplementation(async () => {
			const result = await refresh();
			settled.resolve();
			return result;
		});
		const session = mountSession();
		server.use(
			http.post("*/auth/refresh", () => new HttpResponse(null, { status: 503 }), { once: true }),
		);
		await advance(1000);
		// Advancing timers does not drain the failed request; finish it before later activity.
		await act(async () => settled.promise);
		await advance(5000);
		expect(session.userCalls()).toBe(0);
		expect(session.refreshCalls()).toBe(0);
		act(() => {
			window.dispatchEvent(new Event("keydown"));
		});
		await act(async () => vi.waitFor(() => expect(session.userCalls()).toBe(1)));
		expect(session.refreshCalls()).toBe(1);
		await advance(5000);
		expect(session.refreshCalls()).toBe(1);
	});

	it("renews a full-day cookie hourly while active but not indefinitely while idle", async () => {
		const session = mountSession(24 * 60 * 60);
		await advance(60 * 60_000);
		await act(async () => vi.waitFor(() => expect(session.userCalls()).toBe(1)));
		await advance(2 * 60 * 60_000);
		expect(session.refreshCalls()).toBe(1);
		act(() => {
			window.dispatchEvent(new Event("keydown"));
		});
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(2)));
	});

	it("does not rotate on every activity event when the absolute expiry stays unchanged", async () => {
		const session = mountSession(24 * 60 * 60);
		const fixedIdentity = userPayload(24 * 60 * 60);
		server.use(http.get("*/user", () => HttpResponse.json(fixedIdentity)));
		await advance(60 * 60_000);
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(1)));
		await advance(11_000);
		act(() => {
			window.dispatchEvent(new Event("keydown"));
		});
		await advance(11_000);
		act(() => {
			window.dispatchEvent(new Event("keydown"));
		});
		expect(session.refreshCalls()).toBe(1);
		await advance(60 * 60_000);
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(2)));
	});

	it("checks the unchanged absolute deadline instead of postponing it for an hour", async () => {
		const session = mountSession();
		const fixedIdentity = userPayload(61);
		server.use(http.get("*/user", () => HttpResponse.json(fixedIdentity)));
		await advance(1000);
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(1)));
		await advance(11_000);
		act(() => {
			window.dispatchEvent(new Event("keydown"));
		});
		await advance(30_000);
		expect(session.refreshCalls()).toBe(1);
		await advance(19_000);
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(2)));
	});

	it("bounds renewal after a successful rotation even when identity revalidation fails", async () => {
		const session = mountSession(24 * 60 * 60);
		server.use(http.get("*/user", () => new HttpResponse(null, { status: 503 })));
		await advance(60 * 60_000);
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(1)));
		await advance(11_000);
		act(() => {
			window.dispatchEvent(new Event("keydown"));
		});
		await advance(11_000);
		act(() => {
			window.dispatchEvent(new Event("keydown"));
		});
		expect(session.refreshCalls()).toBe(1);
		await advance(60 * 60_000);
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(2)));
	});

	it("does not renew a hidden tab until it becomes visible", async () => {
		const visibility = vi.spyOn(document, "visibilityState", "get").mockReturnValue("hidden");
		const session = mountSession();
		await advance(2000);
		expect(session.refreshCalls()).toBe(0);
		visibility.mockReturnValue("visible");
		act(() => {
			document.dispatchEvent(new Event("visibilitychange"));
		});
		await act(async () => vi.waitFor(() => expect(session.refreshCalls()).toBe(1)));
	});

	it.each([
		[
			"stays signed in when another address already renewed the cookie",
			() => HttpResponse.json(userPayload(3600)),
			0,
		],
		[
			"signs out when the identity is refused as well",
			() => new HttpResponse(null, { status: 401 }),
			1,
		],
	])("after a refused renewal, %s", async (_name, identity, signOuts) => {
		const assign = vi.fn();
		const realLocation = window.location;
		Object.defineProperty(window, "location", {
			configurable: true,
			value: { assign, pathname: "/w/acme/overview", search: "", origin: "http://localhost" },
		});
		try {
			mountSession();
			let refused = 0;
			server.use(
				http.post("*/auth/refresh", () => {
					refused += 1;
					return new HttpResponse(null, { status: 401 });
				}),
				http.get("*/user", identity),
			);
			await advance(1000);
			await act(async () => vi.waitFor(() => expect(refused).toBe(1)));
			await advance(1000);
			expect(assign).toHaveBeenCalledTimes(signOuts);
		} finally {
			Object.defineProperty(window, "location", { configurable: true, value: realLocation });
		}
	});

	it("removes the timer and activity listeners when unmounted", async () => {
		const session = mountSession();
		session.unmount();
		await advance(120_000);
		act(() => {
			window.dispatchEvent(new Event("pointerdown"));
		});
		expect(session.refreshCalls()).toBe(0);
	});
});
