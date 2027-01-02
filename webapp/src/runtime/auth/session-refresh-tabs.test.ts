import { locks } from "node:worker_threads";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { deferred } from "@/test/async";

import type { SessionRequests } from "./session-requests";

const refreshMock = vi.fn<SessionRequests["renew"]>();

const rotated = { response: new Response(null, { status: 204 }) };

// Separate module instances model the separate JavaScript heaps of browser tabs.
async function tab() {
	vi.resetModules();
	const { installSessionRequests } = await import("./session-requests");
	installSessionRequests({
		identityKey: vi.fn(),
		readIdentity: vi.fn(),
		signOut: vi.fn(),
		renew: refreshMock,
	});
	return import("./session-refresh");
}

async function tabs() {
	return [await tab(), await tab()] as const;
}

describe("refresh across tabs", () => {
	beforeEach(() => {
		window.localStorage.clear();
		refreshMock.mockReset();
	});
	afterEach(() => {
		vi.useRealTimers();
		vi.restoreAllMocks();
		vi.unstubAllGlobals();
	});

	it("runs one refresh with Web Locks even while its response is delayed", async () => {
		vi.stubGlobal("navigator", { locks });
		const [first, second] = await tabs();
		const response = deferred<typeof rotated>();
		refreshMock.mockReturnValue(response.promise);

		const a = first.refreshAccessToken();
		await vi.waitFor(() => expect(refreshMock).toHaveBeenCalledOnce());
		const b = second.refreshAccessToken();
		response.resolve(rotated);
		await expect(Promise.all([a, b])).resolves.toStrictEqual(["refreshed", "refreshed"]);

		expect(refreshMock).toHaveBeenCalledOnce();
	});
	it("releases Web Locks after a failed refresh without retrying the request", async () => {
		vi.stubGlobal("navigator", { locks });
		const [first, second] = await tabs();
		refreshMock.mockRejectedValueOnce(new Error("offline")).mockResolvedValueOnce(rotated);

		await expect(first.refreshAccessToken()).resolves.toBe("unavailable");
		await expect(second.refreshAccessToken()).resolves.toBe("refreshed");

		expect(refreshMock).toHaveBeenCalledTimes(2);
	});

	it("renews without a lock where the browser has no Web Locks", async () => {
		vi.stubGlobal("navigator", { locks: undefined });
		const [first] = await tabs();
		refreshMock.mockResolvedValue(rotated);

		await expect(first.refreshAccessToken()).resolves.toBe("refreshed");

		expect(refreshMock).toHaveBeenCalledOnce();
	});

	it("renews when Web Locks rejects acquisition", async () => {
		vi.stubGlobal("navigator", {
			locks: {
				request: vi.fn().mockRejectedValue(new DOMException("Lock disabled", "SecurityError")),
			},
		});
		const [first] = await tabs();
		refreshMock.mockResolvedValue(rotated);

		await expect(first.refreshAccessToken()).resolves.toBe("refreshed");
		expect(refreshMock).toHaveBeenCalledOnce();
	});

	it("renews past a stalled Web Lock", async () => {
		vi.stubGlobal("navigator", { locks });
		vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "Date", "performance"] });
		// AbortSignal.timeout uses a platform timer; use the test clock for its deadline.
		vi.spyOn(AbortSignal, "timeout").mockImplementation((ms) => {
			const controller = new AbortController();
			// oxlint-disable-next-line no-restricted-globals -- fake timers are on; this moves AbortSignal.timeout onto the test clock
			setTimeout(() => controller.abort(new DOMException("Lock wait expired", "TimeoutError")), ms);
			return controller.signal;
		});
		const [first, second] = await tabs();
		const stalled = deferred<typeof rotated>();
		refreshMock.mockReturnValueOnce(stalled.promise).mockResolvedValueOnce(rotated);
		const a = first.refreshAccessToken();
		await vi.waitFor(() => expect(refreshMock).toHaveBeenCalledOnce());
		const b = second.refreshAccessToken();
		try {
			await vi.advanceTimersByTimeAsync(6000);
			await vi.waitFor(() => expect(refreshMock).toHaveBeenCalledTimes(2));
			await expect(b).resolves.toBe("refreshed");
			stalled.reject(new Error("offline"));
			await expect(a).resolves.toBe("unavailable");
			expect(refreshMock).toHaveBeenCalledTimes(2);
		} finally {
			stalled.resolve(rotated);
			await Promise.all([a, b]);
		}
	});
});
