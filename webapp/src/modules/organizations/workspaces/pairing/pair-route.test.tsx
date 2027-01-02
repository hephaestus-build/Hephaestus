import { focusManager, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, delay, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { getHostPairingQueryKey } from "@/api/@tanstack/react-query.gen";
import type { HostPairingRequest } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType, type ProblemTypeSlug } from "@/lib/problem-detail";
import { currentUser } from "@/mocks/fixtures/auth";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { authClient } from "@/runtime/auth/auth-client";
import { currentUserQueryOptions } from "@/runtime/auth/guard";
import { SessionKeepAlive } from "@/runtime/auth/use-session-keep-alive";
import { minutesAfter, minutesBefore } from "@/stories/story-clock";
import { deferred } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAt,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

const PAIRING_ID = "4b8f0c1e-2b47-4d55-9f0e-1c2d3e4f5a6b";
const PAIR_URL = `/pair?request=${PAIRING_ID}`;
const REQUEST = `*/user/host-pairings/${PAIRING_ID}`;
const APPROVAL = `${REQUEST}/approval`;
const REFUSAL = `${REQUEST}/refusal`;
const UNAVAILABLE = "This pairing request is no longer available";
const READ_KEY = getHostPairingQueryKey({ path: { pairingId: PAIRING_ID } });

function pairingRequest(): Wire<HostPairingRequest> {
	return {
		pairingId: PAIRING_ID,
		clientKind: "FIGMA_PLUGIN",
		deviceLabel: "Maple’s editor",
		createdAt: minutesBefore(1).toISOString(),
		expiresAt: minutesAfter(4).toISOString(),
		codeChoices: ["BCDFGHJK", "LMNPQRST", "VWXZBCDF"],
	};
}

function problem(
	status: number,
	slug?: ProblemTypeSlug | "about:blank",
	headers?: Record<string, string>,
) {
	const type = slug === undefined || slug === "about:blank" ? slug : problemType(slug);
	return HttpResponse.json(
		{
			status,
			title: "Request refused",
			type,
		},
		{ status, headers: { "Content-Type": "application/problem+json", ...headers } },
	);
}

/** A button that a limit holds stays focusable, so it says `aria-disabled` in place of `disabled`. */
function refusesPress(button: HTMLElement): boolean {
	return button.matches(":disabled, [aria-disabled='true']");
}

async function pickAndApprove() {
	await userEvent.click(await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT));
	await userEvent.click(screen.getByRole("button", { name: "Approve" }));
}

beforeAll(async () => loadRouteCode("/pair", "/login"), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get(REQUEST, () => HttpResponse.json(pairingRequest())),
	);
});

describe("the editor pairing route", () => {
	it.each(["/pair", "/pair?request=invalid"])(
		"asks the member to start from the editor when %s names no valid request",
		async (url) => {
			const read = vi.fn(() => HttpResponse.json(pairingRequest()));
			server.use(http.get("*/user/host-pairings/:pairingId", read));
			renderRouteAt(url);
			await screen.findByText("Start from the editor", undefined, ROUTE_RENDER_WAIT);
			expect(read).not.toHaveBeenCalled();
		},
	);

	it("loads the request by id and offers the three codes from the response", async () => {
		const held = deferred();
		server.use(
			http.get(REQUEST, async () => {
				await held.promise;
				return HttpResponse.json(pairingRequest());
			}),
		);
		renderRouteAt(PAIR_URL);
		await screen.findByRole("region", { name: "Connect an editor", busy: true }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("radio")).toBeNull();
		held.resolve();
		await screen.findByRole(
			"radiogroup",
			{ name: "Pick the code your editor shows" },
			ROUTE_RENDER_WAIT,
		);
		expect(screen.getAllByRole("radio")).toHaveLength(3);
		screen.getByText("Maple’s editor");
	});

	it.each([
		["one code", ["BCDFGHJK"]],
		["a repeated code", ["BCDFGHJK", "LMNPQRST", "BCDFGHJK"]],
	] as const)("shows a read error when the request contains %s", async (_label, codeChoices) => {
		const read = vi.fn(() => HttpResponse.json({ ...pairingRequest(), codeChoices }));
		server.use(http.get(REQUEST, read));
		const queryClient = testQueryClient();
		renderRouteAt(PAIR_URL, queryClient);
		await screen.findByText("We could not load this request", undefined, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), ROUTE_RENDER_WAIT);
		expect(read).toHaveBeenCalledOnce();
		expect(screen.queryByRole("radio")).toBeNull();
		expect(screen.queryByRole("button", { name: "Approve" })).toBeNull();
	});

	it("sends the shown account and only the chosen code when approving", async () => {
		let body: unknown;
		server.use(
			http.post(APPROVAL, async ({ request }) => {
				body = await request.json();
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const { router } = renderRouteAtWithRouter(PAIR_URL);
		await pickAndApprove();
		await screen.findByText("Request approved", undefined, ROUTE_RENDER_WAIT);
		expect(body).toStrictEqual({ expectedAccountId: currentUser.id, userCode: "LMNPQRST" });

		const read = vi.fn(() => problem(404, "pairing-unavailable"));
		server.use(http.get(REQUEST, read));
		await act(async () => router.navigate({ to: "/pair", search: {} }));
		await act(async () => router.navigate({ to: "/pair", search: { request: PAIRING_ID } }));
		await screen.findByText("Request approved", undefined, ROUTE_RENDER_WAIT);
		expect(read).not.toHaveBeenCalled();
	});

	it("sends the shown account and no code when declining", async () => {
		let body: unknown;
		server.use(
			http.post(REFUSAL, async ({ request }) => {
				body = await request.json().catch(() => undefined);
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt(PAIR_URL);
		await userEvent.click(
			await screen.findByRole("button", { name: "Decline" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("Request declined", undefined, ROUTE_RENDER_WAIT);
		expect(body).toStrictEqual({ expectedAccountId: currentUser.id });
	});

	it("ends the request after a wrong pick and gives the same guidance as an expired request", async () => {
		const approve = vi.fn(() => problem(404, "pairing-unavailable"));
		server.use(http.post(APPROVAL, approve));
		renderRouteAt(PAIR_URL);
		await pickAndApprove();
		await screen.findByText(UNAVAILABLE, { exact: false }, ROUTE_RENDER_WAIT);
		expect(
			screen.getByText("Start pairing again in your editor.", { exact: false }),
		).not.toBeNull();
		expect(screen.queryByRole("radio")).toBeNull();
		expect(screen.queryByRole("button", { name: "Approve" })).toBeNull();
		expect(approve).toHaveBeenCalledOnce();
	});

	it("shows the request as unavailable when it is unknown or has expired", async () => {
		server.use(http.get(REQUEST, () => problem(404, "pairing-unavailable")));
		renderRouteAt(PAIR_URL);
		await screen.findByText(UNAVAILABLE, { exact: false }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Approve" })).toBeNull();
	});

	it("shows the attempt limit and retry time from the approval response", async () => {
		server.use(http.post(APPROVAL, () => problem(429, "attempt-limit", { "Retry-After": "600" })));
		renderRouteAt(PAIR_URL);
		await pickAndApprove();
		await screen.findByText("Too many wrong codes", undefined, ROUTE_RENDER_WAIT);
		expect(screen.getByText(/^Try again after /u).textContent).toMatch(/\d:\d\d [ap]m\.$/u);
	});

	it.each([
		[
			"Decline",
			401,
			"account-not-active",
			REFUSAL,
			"account-not-active",
			"Your account cannot connect an editor",
		],
		[
			"Approve",
			401,
			"account-not-active",
			APPROVAL,
			"account-not-active",
			"Your account cannot connect an editor",
		],
		["Decline", 403, "about:blank", REFUSAL, undefined, "We could not send your answer"],
	] as const)(
		"keeps the request open after %s returns %i (%s)",
		async (action, status, _label, endpoint, slug, message) => {
			server.use(http.post(endpoint, () => problem(status, slug)));
			renderRouteAt(PAIR_URL);
			await userEvent.click(
				await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT),
			);
			await userEvent.click(screen.getByRole("button", { name: action }));
			await screen.findByText(message, undefined, ROUTE_RENDER_WAIT);
			expect(screen.getAllByRole("radio")).toHaveLength(3);
		},
	);

	it.each([
		["Approve", APPROVAL],
		["Decline", REFUSAL],
	] as const)(
		"after %s returns 429 (about:blank), blocks both answers and reads again at Retry-After",
		async (action, endpoint) => {
			const answer = vi.fn(() => problem(429, undefined, { "Retry-After": "1" }));
			server.use(http.post(endpoint, answer));
			renderRouteAt(PAIR_URL);
			const radio = await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT);
			await userEvent.click(radio);
			const read = vi.fn(() => problem(404, "pairing-unavailable"));
			server.use(http.get(REQUEST, read));
			await userEvent.click(screen.getByRole("button", { name: action }));
			await screen.findByText("Too many requests", undefined, ROUTE_RENDER_WAIT);
			screen.getByText(/^Try again after /u);
			expect(refusesPress(screen.getByRole("button", { name: "Approve" }))).toBe(true);
			expect(refusesPress(screen.getByRole("button", { name: "Decline" }))).toBe(true);
			expect(read).not.toHaveBeenCalled();
			await screen.findByText(UNAVAILABLE, undefined, ROUTE_RENDER_WAIT);
			expect(read).toHaveBeenCalledOnce();
			expect(answer).toHaveBeenCalledOnce();
		},
	);

	it("keeps the request and the limit notice when the read at Retry-After is also limited", async () => {
		const answer = vi.fn(() => problem(429, undefined, { "Retry-After": "1" }));
		server.use(http.post(REFUSAL, answer));
		const queryClient = testQueryClient();
		renderRouteAtWithRouter(PAIR_URL, queryClient);
		const code = await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT);
		await userEvent.click(code);
		let readAt = new Date();
		const read = vi.fn(() => {
			readAt = new Date();
			return problem(429, undefined, { "Retry-After": "600" });
		});
		server.use(http.get(REQUEST, read));
		const answeredAt = new Date();
		await userEvent.click(screen.getByRole("button", { name: "Decline" }));
		await screen.findByText("Too many requests", undefined, ROUTE_RENDER_WAIT);
		const answerLimit = screen.getByText(/^Try again after /u).textContent;
		expect(read).not.toHaveBeenCalled();

		await waitFor(() => expect(read).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);
		expect(readAt.getTime() - answeredAt.getTime()).toBeGreaterThanOrEqual(1000);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), ROUTE_RENDER_WAIT);
		// The notice now names the read's limit, 10 minutes after the answer's.
		await waitFor(
			() => expect(screen.getByText(/^Try again after /u).textContent).not.toBe(answerLimit),
			ROUTE_RENDER_WAIT,
		);
		screen.getByText("Too many requests");
		expect(screen.getByRole("radio", { name: "LMNP-QRST", checked: true })).toBe(code);
		expect(refusesPress(screen.getByRole("button", { name: "Approve" }))).toBe(true);
		expect(refusesPress(screen.getByRole("button", { name: "Decline" }))).toBe(true);
		expect(read).toHaveBeenCalledOnce();
		expect(answer).toHaveBeenCalledOnce();
	});

	it("clears the answer backoff timer when leaving the request and resumes it on return", async () => {
		server.use(http.post(REFUSAL, () => problem(429, undefined, { "Retry-After": "1" })));
		const { router } = renderRouteAtWithRouter(PAIR_URL);
		await userEvent.click(
			await screen.findByRole("button", { name: "Decline" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("Too many requests", undefined, ROUTE_RENDER_WAIT);
		const read = vi.fn(() => problem(404, "pairing-unavailable"));
		server.use(http.get(REQUEST, read));
		await act(async () => router.navigate({ to: "/pair", search: {} }));
		await screen.findByText("Start from the editor", undefined, ROUTE_RENDER_WAIT);
		await delay(1100);
		expect(read).not.toHaveBeenCalled();
		await act(async () => router.navigate({ to: "/pair", search: { request: PAIRING_ID } }));
		await screen.findByText(UNAVAILABLE, undefined, ROUTE_RENDER_WAIT);
		expect(read).toHaveBeenCalledOnce();
	});

	it("starts a fresh deadline read and holds answers on return until its replacement completes", async () => {
		server.use(http.post(REFUSAL, () => problem(429, undefined, { "Retry-After": "1" })));
		const queryClient = testQueryClient();
		const { router } = renderRouteAtWithRouter(PAIR_URL, queryClient);
		await screen.findByRole("button", { name: "Decline" }, ROUTE_RENDER_WAIT);
		const older = deferred();
		const deadline = deferred();
		const replacement = deferred();
		const olderRead = vi.fn<(signal: AbortSignal) => void>();
		const deadlineRead = vi.fn<(signal: AbortSignal) => void>();
		const replacementRead = vi.fn();
		server.use(
			http.get(
				REQUEST,
				async ({ request }) => {
					olderRead(request.signal);
					await older.promise;
					return HttpResponse.json(pairingRequest());
				},
				{ once: true },
			),
			http.get(
				REQUEST,
				async ({ request }) => {
					deadlineRead(request.signal);
					await deadline.promise;
					return HttpResponse.json(pairingRequest());
				},
				{ once: true },
			),
			http.get(REQUEST, async () => {
				replacementRead();
				await replacement.promise;
				return HttpResponse.json({ ...pairingRequest(), deviceLabel: "Maple’s rechecked editor" });
			}),
		);
		try {
			await act(async () => {
				void queryClient.invalidateQueries({ queryKey: READ_KEY });
			});
			await waitFor(() => expect(olderRead).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);
			await userEvent.click(screen.getByRole("button", { name: "Decline" }));
			await waitFor(() => expect(deadlineRead).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);
			expect(olderRead).toHaveBeenCalledWith(expect.objectContaining({ aborted: true }));
			expect(refusesPress(screen.getByRole("button", { name: "Decline" }))).toBe(true);
			await act(async () => router.navigate({ to: "/pair", search: {} }));
			await screen.findByText("Start from the editor", undefined, ROUTE_RENDER_WAIT);
			expect(deadlineRead).toHaveBeenCalledWith(expect.objectContaining({ aborted: true }));
			await act(async () => router.navigate({ to: "/pair", search: { request: PAIRING_ID } }));
			await waitFor(() => expect(replacementRead).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);
			expect(refusesPress(screen.getByRole("button", { name: "Decline" }))).toBe(true);
			await act(async () => replacement.resolve());
			await screen.findByText("Maple’s rechecked editor", undefined, ROUTE_RENDER_WAIT);
			await waitFor(
				() => expect(refusesPress(screen.getByRole("button", { name: "Decline" }))).toBe(false),
				ROUTE_RENDER_WAIT,
			);
		} finally {
			older.resolve();
			deadline.resolve();
			replacement.resolve();
		}
	});

	it("enables both answers when the final replacement of the deadline read succeeds", async () => {
		server.use(http.post(REFUSAL, () => problem(429, undefined, { "Retry-After": "1" })));
		const queryClient = testQueryClient();
		renderRouteAt(PAIR_URL, queryClient);
		await userEvent.click(
			await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT),
		);
		const decline = screen.getByRole("button", { name: "Decline" });
		const approve = screen.getByRole("button", { name: "Approve" });
		const held = deferred();
		const signals: AbortSignal[] = [];
		const read = vi.fn(async ({ request }: { request: Request }) => {
			signals.push(request.signal);
			await held.promise;
			return HttpResponse.json({ ...pairingRequest(), deviceLabel: "Maple’s rechecked editor" });
		});
		server.use(http.get(REQUEST, read));
		try {
			await userEvent.click(decline);
			await waitFor(() => expect(read).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);
			for (const readCount of [2, 3]) {
				await act(async () => {
					void queryClient.invalidateQueries({ queryKey: READ_KEY });
				});
				await waitFor(() => expect(read).toHaveBeenCalledTimes(readCount), ROUTE_RENDER_WAIT);
			}
			expect(signals.map((signal) => signal.aborted)).toStrictEqual([true, true, false]);
			expect(refusesPress(approve)).toBe(true);
			expect(refusesPress(decline)).toBe(true);
			await act(async () => held.resolve());
			await screen.findByText("Maple’s rechecked editor", undefined, ROUTE_RENDER_WAIT);
			await waitFor(() => {
				expect(refusesPress(approve)).toBe(false);
				expect(refusesPress(decline)).toBe(false);
			});
		} finally {
			held.resolve();
		}
	});

	it("keeps Approve focusable when a limit ends before a code is picked", async () => {
		server.use(http.post(REFUSAL, () => problem(429, undefined, { "Retry-After": "1" })));
		renderRouteAt(PAIR_URL);
		const decline = await screen.findByRole("button", { name: "Decline" }, ROUTE_RENDER_WAIT);
		await userEvent.click(decline);
		await screen.findByText("Too many requests", undefined, ROUTE_RENDER_WAIT);
		const approve = screen.getByRole("button", { name: "Approve" });
		approve.focus();
		await waitFor(() => expect(refusesPress(decline)).toBe(false), ROUTE_RENDER_WAIT);
		expect(approve.getAttribute("aria-disabled")).toBe("true");
		expect(approve.hasAttribute("disabled")).toBe(false);
		expect(document.activeElement).toBe(approve);
	});

	it("moves focus to the page when Retry leaves to read again and the read fails", async () => {
		server.use(
			http.get(REQUEST, () => problem(429, undefined, { "Retry-After": "1" }), { once: true }),
			http.get(REQUEST, () => problem(403)),
		);
		renderRouteAt(PAIR_URL);
		const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(refusesPress(retry)).toBe(false), ROUTE_RENDER_WAIT);
		await userEvent.click(retry);
		await waitFor(
			() => expect(screen.queryByRole("button", { name: /^Retry/u })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(document.activeElement?.id).toBe("main-content"));
	});

	it("shows Retry disabled without a spinner after a first-load 429 and enables it at Retry-After", async () => {
		const limited = vi.fn(() => problem(429, undefined, { "Retry-After": "1" }));
		const ready = vi.fn(() => HttpResponse.json(pairingRequest()));
		server.use(http.get(REQUEST, limited, { once: true }), http.get(REQUEST, ready));
		renderRouteAt(PAIR_URL);
		await screen.findByText(/^Try again after /u, undefined, ROUTE_RENDER_WAIT);
		const retry = screen.getByRole("button", { name: "Retry" });
		expect(refusesPress(retry)).toBe(true);
		expect(screen.queryByRole("button", { name: "Retrying…" })).toBeNull();
		expect(screen.queryByRole("radio")).toBeNull();
		await waitFor(() => expect(refusesPress(retry)).toBe(false), ROUTE_RENDER_WAIT);
		expect(ready).not.toHaveBeenCalled();
		await userEvent.click(retry);
		await screen.findByRole(
			"radiogroup",
			{ name: "Pick the code your editor shows" },
			ROUTE_RENDER_WAIT,
		);
		expect(limited).toHaveBeenCalledOnce();
		expect(ready).toHaveBeenCalledOnce();
	});

	it("retries on remount after the first-load backoff has elapsed", async () => {
		const limited = vi.fn(() => problem(429, undefined, { "Retry-After": "1" }));
		const ready = vi.fn(() => HttpResponse.json(pairingRequest()));
		server.use(http.get(REQUEST, limited, { once: true }), http.get(REQUEST, ready));
		const { router } = renderRouteAtWithRouter(PAIR_URL);
		const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(refusesPress(retry)).toBe(false), ROUTE_RENDER_WAIT);
		expect(ready).not.toHaveBeenCalled();
		await act(async () => router.navigate({ to: "/pair", search: {} }));
		await act(async () => router.navigate({ to: "/pair", search: { request: PAIRING_ID } }));
		await screen.findByRole("button", { name: "Decline" }, ROUTE_RENDER_WAIT);
		expect(ready).toHaveBeenCalledOnce();
	});

	it("retries on return when the first-load backoff elapsed while away", async () => {
		const ready = vi.fn(() => HttpResponse.json(pairingRequest()));
		server.use(
			http.get(REQUEST, () => problem(429, undefined, { "Retry-After": "1" }), { once: true }),
			http.get(REQUEST, ready),
		);
		const { router } = renderRouteAtWithRouter(PAIR_URL);
		const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		expect(refusesPress(retry)).toBe(true);
		await act(async () => router.navigate({ to: "/pair", search: {} }));
		await screen.findByText("Start from the editor", undefined, ROUTE_RENDER_WAIT);
		await delay(1100);
		expect(ready).not.toHaveBeenCalled();
		await act(async () => router.navigate({ to: "/pair", search: { request: PAIRING_ID } }));
		await screen.findByRole("button", { name: "Decline" });
		expect(ready).toHaveBeenCalledOnce();
	});

	it("keeps the last good read, retries once, and blocks refocus and remount after a second 429", async () => {
		const read = vi.fn(() => HttpResponse.json(pairingRequest()));
		server.use(http.get(REQUEST, read));
		const queryClient = testQueryClient();
		const { router } = renderRouteAtWithRouter(PAIR_URL, queryClient);
		const code = await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT);
		await userEvent.click(code);

		const retry = deferred();
		const limited = vi.fn(async () => {
			await retry.promise;
			return problem(429, undefined, { "Retry-After": "600" });
		});
		let sentAt = new Date();
		const limit = vi.fn(() => {
			sentAt = new Date();
			return problem(429, undefined, { "Retry-After": "1" });
		});
		server.use(http.get(REQUEST, limit, { once: true }), http.get(REQUEST, limited));
		await act(async () => {
			void queryClient.invalidateQueries({ queryKey: READ_KEY });
		});
		await screen.findByText("Too many requests", undefined, ROUTE_RENDER_WAIT);
		screen.getByText(/^Try again after /u);
		expect(screen.getByRole("radio", { name: "LMNP-QRST", checked: true })).toBe(code);
		expect(limited).not.toHaveBeenCalled();

		await waitFor(() => expect(limited).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);
		const retriedAt = new Date();
		expect(retriedAt.getTime() - sentAt.getTime()).toBeGreaterThanOrEqual(1000);
		await act(async () => retry.resolve());
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), ROUTE_RENDER_WAIT);
		try {
			await act(async () => {
				focusManager.setFocused(false);
				focusManager.setFocused(true);
			});
			expect(limited).toHaveBeenCalledOnce();
			expect(screen.getByRole("radio", { name: "LMNP-QRST", checked: true })).toBe(code);
			await act(async () => router.navigate({ to: "/pair", search: {} }));
			await act(async () => router.navigate({ to: "/pair", search: { request: PAIRING_ID } }));
			await screen.findByText("Too many requests", undefined, ROUTE_RENDER_WAIT);
			expect(limited).toHaveBeenCalledOnce();
		} finally {
			act(() => focusManager.setFocused(undefined));
		}
	});

	it("uses the default read retry after a 503 and keeps the selected code", async () => {
		const queryClient = testQueryClient();
		renderRouteAt(PAIR_URL, queryClient);
		const code = await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT);
		await userEvent.click(code);

		const busy = vi.fn(() => problem(503));
		const held = deferred();
		const ready = vi.fn(async () => {
			await held.promise;
			return HttpResponse.json(pairingRequest());
		});
		server.use(http.get(REQUEST, busy, { once: true }), http.get(REQUEST, ready));
		await act(async () => {
			void queryClient.invalidateQueries({ queryKey: READ_KEY });
		});
		await waitFor(() => expect(ready).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);
		expect(busy).toHaveBeenCalledOnce();
		expect(screen.getByRole("radio", { name: "LMNP-QRST", checked: true })).toBe(code);
		await act(async () => held.resolve());
		await waitFor(() => expect(queryClient.isFetching()).toBe(0), ROUTE_RENDER_WAIT);
		expect(screen.getByRole("radio", { name: "LMNP-QRST", checked: true })).toBe(code);
	});

	it("shows a read error for a 404 with another problem type", async () => {
		server.use(http.get(REQUEST, () => problem(404)));
		renderRouteAt(PAIR_URL);
		await screen.findByText("We could not find this request", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(UNAVAILABLE)).toBeNull();
	});

	it.each(["concurrent-modification", "about:blank"] as const)(
		"re-reads after a 409 (%s) and asks for a new pick without resending",
		async (type) => {
			const approve = vi.fn(() => problem(409, type));
			server.use(http.post(APPROVAL, approve));
			renderRouteAt(PAIR_URL);
			await userEvent.click(
				await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT),
			);
			const read = vi.fn(() =>
				HttpResponse.json({ ...pairingRequest(), deviceLabel: "Maple’s updated editor" }),
			);
			server.use(http.get(REQUEST, read));
			await userEvent.click(screen.getByRole("button", { name: "Approve" }));
			await screen.findByText("Maple’s updated editor", undefined, ROUTE_RENDER_WAIT);
			screen.getByText("This request changed");
			screen.getByText("Pick the code again.");
			expect(screen.getAllByRole("radio", { checked: false })).toHaveLength(3);
			expect(read).toHaveBeenCalledOnce();
			expect(approve).toHaveBeenCalledOnce();
		},
	);

	it.each([
		[
			"Approve",
			APPROVAL,
			{ expectedAccountId: currentUser.id, userCode: "LMNPQRST" },
			() => HttpResponse.json({ ...pairingRequest(), deviceLabel: "Maple’s updated editor" }),
			"Maple’s updated editor",
			3,
		],
		[
			"Decline",
			REFUSAL,
			{ expectedAccountId: currentUser.id },
			() => problem(404, "pairing-unavailable"),
			UNAVAILABLE,
			0,
		],
	] as const)(
		"refreshes the identity and pairing after %s returns account-changed",
		async (action, endpoint, expectedBody, readResponse, nextRequestLabel, codeCount) => {
			const previousAccount = { ...currentUser, username: "maple", displayName: "Maple" };
			const nextAccount = {
				...previousAccount,
				id: 4242,
				identityProvider: "GITLAB",
			};
			let signedIn = previousAccount;
			const identity = vi.fn(() => HttpResponse.json(signedIn));
			const read = vi.fn(readResponse);
			let body: unknown;
			const answer = vi.fn(async ({ request }: { request: Request }) => {
				body = await request.json();
				signedIn = nextAccount;
				return problem(409, "account-changed");
			});
			const queryClient = testQueryClient({ staleTime: 30_000 });
			server.use(http.get("*/user", () => HttpResponse.json(previousAccount)));
			renderRouteAt(PAIR_URL, queryClient);
			await userEvent.click(
				await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT),
			);
			const cached = pairingRequest();
			queryClient.setQueryData([...READ_KEY, "4242"], {
				step: "request",
				request: {
					...cached,
					deviceLabel: "Maple’s cached editor",
					createdAt: new Date(cached.createdAt),
					expiresAt: new Date(cached.expiresAt),
				},
			});
			server.use(
				http.get("*/user", identity),
				http.get(REQUEST, read),
				http.post(endpoint, answer),
			);
			expect(screen.getByText("maple on GitHub").parentElement?.textContent).toBe(
				"Signed in as maple on GitHub.",
			);
			await userEvent.click(screen.getByRole("button", { name: action }));
			await screen.findByText("Your signed-in account changed");
			const page = screen.getByRole("region", { name: "Connect an editor" });
			expect(within(page).getByRole("alert").textContent).toContain(
				"Signed in as maple on GitLab.",
			);
			expect(screen.queryByText("This request changed")).toBeNull();
			await screen.findByText(nextRequestLabel, undefined, ROUTE_RENDER_WAIT);
			expect(screen.queryAllByRole("radio", { checked: false })).toHaveLength(codeCount);
			expect(screen.queryByText("Maple’s cached editor")).toBeNull();
			expect(identity).toHaveBeenCalledTimes(2);
			expect(read).toHaveBeenCalledOnce();
			expect(answer).toHaveBeenCalledOnce();
			expect(body).toStrictEqual(expectedBody);
		},
	);

	it("reads again after the approval response is lost without sending another answer", async () => {
		const approve = vi.fn(() => {
			server.use(http.get(REQUEST, () => problem(404, "pairing-unavailable")));
			return HttpResponse.error();
		});
		server.use(http.post(APPROVAL, approve));
		renderRouteAt(PAIR_URL);
		await pickAndApprove();
		await screen.findByText(UNAVAILABLE, { exact: false }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("radio")).toBeNull();
		expect(approve).toHaveBeenCalledOnce();
	});

	it("passes the pairing address to sign-in without reading the request", async () => {
		const read = vi.fn(() => HttpResponse.json(pairingRequest()));
		server.use(
			unauthenticatedUser,
			http.get(REQUEST, read),
			http.get("*/identity-providers", () =>
				HttpResponse.json([
					{
						registrationId: "github",
						displayName: "GitHub",
						providerType: "GITHUB",
						use: "SIGN_IN",
					},
				]),
			),
		);
		const login = vi.spyOn(authClient, "login").mockReturnValue(undefined);
		try {
			const { router } = renderRouteAtWithRouter(PAIR_URL);
			const signIn = await screen.findByRole(
				"button",
				{ name: "Continue with GitHub" },
				ROUTE_RENDER_WAIT,
			);
			expect(router.state.location.pathname).toBe("/login");
			expect(router.state.location.search).toMatchObject({ returnTo: PAIR_URL });
			await userEvent.click(signIn);
			expect(login).toHaveBeenCalledWith("github", PAIR_URL);
			expect(read).not.toHaveBeenCalled();
		} finally {
			login.mockRestore();
		}
	});

	it("returns to sign-in with the pairing URL when the fresh identity read returns 401", async () => {
		const refuse = vi.fn(() => new HttpResponse(null, { status: 204 }));
		server.use(http.post(REFUSAL, refuse));
		renderRouteAt(PAIR_URL);
		const decline = await screen.findByRole("button", { name: "Decline" }, ROUTE_RENDER_WAIT);
		server.use(unauthenticatedUser);
		const { location } = window;
		const { href, origin, pathname, search, hash } = location;
		const assign = vi.fn();
		Object.defineProperty(window, "location", {
			configurable: true,
			value: { href, origin, pathname, search, hash, assign },
		});
		try {
			await userEvent.click(decline);
			const login = new URL("/login", origin);
			login.searchParams.set("returnTo", PAIR_URL);
			await waitFor(() => expect(assign).toHaveBeenCalledWith(login.href), ROUTE_RENDER_WAIT);
			expect(refuse).not.toHaveBeenCalled();
			expect(screen.queryByText("We could not send your answer")).toBeNull();
		} finally {
			Object.defineProperty(window, "location", { configurable: true, value: location });
		}
	});

	it("clears the tab before a keep-alive read can show a different account with the old pairing", async () => {
		const queryClient = testQueryClient();
		const identityKey = currentUserQueryOptions().queryKey;
		const first = { ...currentUser, accessTokenExpiresAt: 1 };
		const second = { ...currentUser, id: 4242, username: "maple" };
		let identity = first;
		const renew = vi.fn(() => {
			identity = { ...first, ...second };
			return new HttpResponse(null, { status: 204 });
		});
		server.use(
			http.get("*/user", () => HttpResponse.json(identity)),
			http.post("*/auth/refresh", renew),
		);
		renderRouteAt(PAIR_URL, queryClient);
		await screen.findByText("Maple’s editor", undefined, ROUTE_RENDER_WAIT);
		const queries = queryClient.getQueryCache();
		const mutations = queryClient.getMutationCache();
		await mutations
			.build(queryClient, { mutationFn: async () => "private reply" })
			.execute(undefined);
		const published = new Set<number | undefined>();
		const unsubscribe = queries.subscribe(() => {
			published.add(queryClient.getQueryData(identityKey)?.id);
		});
		const reload = vi.fn(() => ({ queries: queries.getAll(), mutations: mutations.getAll() }));
		const { location } = window;
		Object.defineProperty(window, "location", {
			configurable: true,
			value: {
				href: location.href,
				origin: location.origin,
				pathname: location.pathname,
				search: location.search,
				reload,
			},
		});
		try {
			render(
				<QueryClientProvider client={queryClient}>
					<SessionKeepAlive />
				</QueryClientProvider>,
			);
			await waitFor(() => expect(reload).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);
			expect(renew).toHaveBeenCalledOnce();
			expect(published).toContain(first.id);
			expect(published).not.toContain(second.id);
			expect(reload).toHaveReturnedWith({ queries: [], mutations: [] });
			expect(screen.queryByText("maple on GitHub")).toBeNull();
		} finally {
			unsubscribe();
			Object.defineProperty(window, "location", { configurable: true, value: location });
		}
	});

	it("reads the request for the next account without showing the previous answer", async () => {
		server.use(http.post(APPROVAL, () => new HttpResponse(null, { status: 204 })));
		const queryClient = testQueryClient({ staleTime: 30_000 });
		renderRouteAt(PAIR_URL, queryClient);
		await pickAndApprove();
		await screen.findByText("Request approved", undefined, ROUTE_RENDER_WAIT);

		server.use(
			http.get("*/user", () => HttpResponse.json({ ...currentUser, id: 4242 })),
			http.get(REQUEST, () => problem(404, "pairing-unavailable")),
		);
		await act(async () =>
			queryClient.invalidateQueries({ queryKey: currentUserQueryOptions().queryKey }),
		);
		await screen.findByText(UNAVAILABLE, { exact: false }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Request approved")).toBeNull();
	});

	it.each(["Approve", "Decline"])(
		"checks the identity again before %s and reads for an account that changed since render",
		async (action) => {
			const approve = vi.fn(() => new HttpResponse(null, { status: 204 }));
			const decline = vi.fn(() => new HttpResponse(null, { status: 204 }));
			server.use(http.post(APPROVAL, approve), http.post(REFUSAL, decline));
			const queryClient = testQueryClient({ staleTime: 30_000 });
			renderRouteAt(PAIR_URL, queryClient);
			await userEvent.click(
				await screen.findByRole("radio", { name: "LMNP-QRST" }, ROUTE_RENDER_WAIT),
			);
			const cached = pairingRequest();
			queryClient.setQueryData([...READ_KEY, "4242"], {
				step: "request",
				request: {
					...cached,
					deviceLabel: "The new account’s previous editor",
					createdAt: new Date(cached.createdAt),
					expiresAt: new Date(cached.expiresAt),
				},
			});
			const identity = vi.fn(() => HttpResponse.json({ ...currentUser, id: 4242 }));
			const read = vi.fn(() =>
				HttpResponse.json({ ...pairingRequest(), deviceLabel: "The new account’s editor" }),
			);
			server.use(http.get("*/user", identity), http.get(REQUEST, read));
			expect(queryClient.getQueryData(currentUserQueryOptions().queryKey)?.id).toBe(currentUser.id);
			await userEvent.click(screen.getByRole("button", { name: action }));
			await screen.findByText("The new account’s editor", undefined, ROUTE_RENDER_WAIT);
			expect(identity).toHaveBeenCalledOnce();
			expect(read).toHaveBeenCalledOnce();
			expect(screen.getAllByRole("radio", { checked: false })).toHaveLength(3);
			expect(approve).not.toHaveBeenCalled();
			expect(decline).not.toHaveBeenCalled();
		},
	);

	it("does not offer a second answer while the first is on its way", async () => {
		const held = deferred();
		const approve = vi.fn(async () => {
			await held.promise;
			return new HttpResponse(null, { status: 204 });
		});
		server.use(http.post(APPROVAL, approve));
		const { router } = renderRouteAtWithRouter(PAIR_URL);
		await pickAndApprove();
		await waitFor(() => expect(approve).toHaveBeenCalledOnce());
		await act(async () => router.navigate({ to: "/pair", search: {} }));
		await act(async () => router.navigate({ to: "/pair", search: { request: PAIRING_ID } }));
		const button = screen.getByRole("button", { name: "Approve" });
		expect(button.getAttribute("aria-disabled")).toBe("true");
		await userEvent.click(button);
		await act(async () => held.resolve());
		await screen.findByText("Request approved", undefined, ROUTE_RENDER_WAIT);
		expect(approve).toHaveBeenCalledOnce();
	});

	it("blocks a second answer after an account switch while approval is pending", async () => {
		const held = deferred();
		const nextAccount = { ...currentUser, id: 4242, username: "maple" };
		let signedIn = currentUser;
		const approve = vi.fn(async () => {
			await held.promise;
			server.use(http.get(REQUEST, () => problem(404, "pairing-unavailable")));
			return new HttpResponse(null, { status: 204 });
		});
		const decline = vi.fn(() => new HttpResponse(null, { status: 204 }));
		server.use(
			http.get("*/user", () => HttpResponse.json(signedIn)),
			http.post(APPROVAL, approve),
			http.post(REFUSAL, decline),
		);
		const queryClient = testQueryClient({ staleTime: 30_000 });
		const identityKey = currentUserQueryOptions().queryKey;
		renderRouteAt(PAIR_URL, queryClient);
		try {
			await pickAndApprove();
			await waitFor(() => expect(approve).toHaveBeenCalledOnce(), ROUTE_RENDER_WAIT);

			signedIn = nextAccount;
			await act(async () => queryClient.invalidateQueries({ queryKey: identityKey }));
			await screen.findByText(/^maple\b/u, undefined, ROUTE_RENDER_WAIT);
			await userEvent.click(
				await screen.findByRole("button", { name: "Decline" }, ROUTE_RENDER_WAIT),
			);
			await waitFor(() => expect(queryClient.isMutating()).toBe(1), ROUTE_RENDER_WAIT);
			expect(decline).not.toHaveBeenCalled();

			await act(async () => held.resolve());
			await screen.findByText(UNAVAILABLE, { exact: false }, ROUTE_RENDER_WAIT);
			expect(screen.queryByText("Request approved")).toBeNull();

			signedIn = currentUser;
			await act(async () => queryClient.invalidateQueries({ queryKey: identityKey }));
			await screen.findByText("Request approved", undefined, ROUTE_RENDER_WAIT);
		} finally {
			held.resolve();
		}
	});
});
