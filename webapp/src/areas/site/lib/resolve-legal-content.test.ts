import { http, HttpResponse } from "msw";
import { afterEach, assert, beforeEach, describe, expect, it } from "vitest";

import { server } from "@/mocks/server";

import { resolveLegalContent } from "./resolve-legal-content";

// MSW clones the body for the response event. End that branch so cancelling the
// application's branch can cancel the underlying stream.
function cancelClone({ response }: { response: Response }) {
	void response.body?.cancel();
}

describe("resolveLegalContent", () => {
	let requestedUrls: string[] = [];

	beforeEach(() => {
		requestedUrls = [];
		server.events.on("response:mocked", cancelClone);
	});

	afterEach(() => {
		server.events.removeListener("response:mocked", cancelClone);
	});

	interface MockedFile {
		status: number;
		body?: string;
		contentType?: string;
	}

	/**
	 * Mounts `files` by exact URL. Anything else answers 404 — what an unmounted legal file looks
	 * like in production, and what the cascade walks past.
	 */
	function mockResponses(files: Record<string, MockedFile>) {
		server.use(
			http.get(/\/legal(?:-overrides|\/_disclaimer)\/[^/]+\.md$/u, ({ request }) => {
				const url = new URL(request.url).pathname;
				requestedUrls.push(url);
				const { status, body = "", contentType = "text/markdown" } = files[url] ?? { status: 404 };
				return new Response(body, { status, headers: { "Content-Type": contentType } });
			}),
		);
	}

	it("prefers the override when present", async () => {
		mockResponses({ "/legal-overrides/privacy.md": { status: 200, body: "# override privacy" } });
		const resolved = await resolveLegalContent("privacy");
		expect(resolved.source).toBe("override");
		expect(resolved.markdown).toContain("override privacy");
	});

	it("falls through to the disclaimer when no override is mounted", async () => {
		mockResponses({ "/legal/_disclaimer/imprint.md": { status: 200, body: "# fallback" } });
		const resolved = await resolveLegalContent("imprint");
		expect(resolved.source).toBe("disclaimer");
		expect(requestedUrls).toStrictEqual([
			"/legal-overrides/imprint.md",
			"/legal/_disclaimer/imprint.md",
		]);
	});

	it.each([
		{ answer: "a missing file", init: { status: 404 } },
		{ answer: "the page itself", init: { status: 200, headers: { "content-type": "text/html" } } },
	])(
		"cancels the body of $answer, which it does not read, so its request ends",
		async ({ init }) => {
			let cancelled = false;
			const override = "/legal-overrides/imprint.md";
			server.use(
				http.get(
					`*${override}`,
					() =>
						new Response(
							new ReadableStream({
								cancel: () => {
									cancelled = true;
								},
							}),
							init,
						),
				),
				http.get("*/legal/_disclaimer/imprint.md", () => new Response("# fallback")),
			);
			const resolved = await resolveLegalContent("imprint");
			expect(resolved.source).toBe("disclaimer");
			expect(cancelled).toBe(true);
		},
	);

	it("rejects SPA-fallback HTML responses so the cascade continues", async () => {
		mockResponses({
			"/legal-overrides/privacy.md": {
				status: 200,
				body: "<!doctype html><html></html>",
				contentType: "text/html",
			},
			"/legal/_disclaimer/privacy.md": { status: 200, body: "# fallback" },
		});
		const resolved = await resolveLegalContent("privacy");
		expect(resolved.source).toBe("disclaimer");
	});

	// Some reverse proxies rewrite misses to a 200 with an empty body instead of
	// the SPA fallback. The cascade must keep walking or we'd render a blank page.
	it("rejects empty/whitespace-only bodies so the cascade continues", async () => {
		mockResponses({
			"/legal-overrides/privacy.md": { status: 200, body: "   \n\t\n  " },
			"/legal/_disclaimer/privacy.md": { status: 200, body: "# fallback" },
		});
		const resolved = await resolveLegalContent("privacy");
		expect(resolved.source).toBe("disclaimer");
	});

	it.each([
		{
			answer: "a server error",
			message: "HTTP 503",
			respond: () => new Response(null, { status: 503 }),
		},
		{
			answer: "a broken connection",
			message: "Failed to fetch",
			respond: () => HttpResponse.error(),
		},
	])(
		"fails after $answer, and does not take the operator's text for missing",
		async ({ message, respond }) => {
			mockResponses({ "/legal/_disclaimer/privacy.md": { status: 200, body: "# fallback" } });
			server.use(http.get("*/legal-overrides/privacy.md", respond));
			await expect(resolveLegalContent("privacy")).rejects.toThrow(message);
		},
	);

	it("re-throws AbortError as a DOMException so teardown is distinguishable", async () => {
		const abort = new DOMException("aborted", "AbortError");
		const signal = AbortSignal.abort(abort);
		const rejection: unknown = await resolveLegalContent("privacy", { signal }).catch(
			(error: unknown) => error,
		);
		assert(rejection instanceof DOMException);
		expect(rejection.name).toBe("AbortError");
		expect(rejection).toBe(abort);
	});
});
