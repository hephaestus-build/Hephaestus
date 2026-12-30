import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { describe, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { QUERY_RETRIES, retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { deferred } from "@/test/async";
import { renderRouteAt, ROUTE_RENDER_WAIT, testQueryClient } from "@/test/router-harness";

interface ReadRetryFixture {
	path: string;
	endpoint: string;
	heading: string;
	loaded: { role: "heading" | "switch" | "link"; name: string | RegExp };
	refusalTitle: string;
	/** The `retrySubject` of the alert, where the page names its Retry. */
	retrySubject?: string;
	prepare: () => void;
	success: () => Response;
}

function unavailable(detail: string) {
	return HttpResponse.json({ status: 503, detail }, { status: 503 });
}

export function holdReadRetry(endpoint: string, success: () => Response) {
	const release = deferred();
	let reads = 0;
	server.use(
		http.get(endpoint, async () => {
			reads += 1;
			if (reads === 1) {
				return unavailable("The service is starting.");
			}
			await release.promise;
			return success();
		}),
	);
	return { readCount: () => reads, finish: release.resolve };
}

export async function expectPendingRetry(
	retry: HTMLElement,
	readCount: () => number,
	user = userEvent.setup(),
	start?: () => void,
	pendingName = "Retrying…",
) {
	const expectedReads = readCount() + 1;
	retry.focus();
	expect(document.activeElement).toBe(retry);
	if (start === undefined) {
		await user.keyboard("{Enter}");
	} else {
		start();
	}
	await waitFor(() => expect(readCount()).toBe(expectedReads), ROUTE_RENDER_WAIT);
	await waitFor(() => expect(retry.getAttribute("aria-disabled")).toBe("true"), ROUTE_RENDER_WAIT);
	expect(screen.getAllByRole("button", { name: pendingName })).toContain(retry);
	expect(document.activeElement).toBe(retry);

	await user.keyboard("{Enter}");
	expect(readCount()).toBe(expectedReads);
}

export function testReadRetry(fixture: ReadRetryFixture) {
	const { path, endpoint, heading, loaded, refusalTitle, retrySubject, prepare, success } = fixture;
	const named = (label: string) =>
		retrySubject === undefined ? label : `${label} (${retrySubject})`;
	const attempts = 1 + QUERY_RETRIES;

	async function startRetry(answer: () => Response, background = false) {
		prepare();
		const user = userEvent.setup();
		const release = deferred();
		const firstReason = "The service is starting.";
		let reads = 0;
		server.use(
			http.get(endpoint, async () => {
				reads += 1;
				if (reads <= attempts) {
					return unavailable(firstReason);
				}
				await release.promise;
				return answer();
			}),
		);
		const client = renderRouteAt(path, testQueryClient({ retry: retryQuery }));

		const retry = await screen.findByRole("button", { name: named("Retry") }, ROUTE_RENDER_WAIT);
		screen.getByText(new RegExp(firstReason, "u"));
		expect(reads).toBe(attempts);
		try {
			await expectPendingRetry(
				retry,
				() => reads,
				user,
				background
					? () => {
							void client.refetchQueries({
								type: "active",
								predicate: (query) => query.state.status === "error",
							});
						}
					: undefined,
				named("Retrying…"),
			);
			screen.getByText(new RegExp(firstReason, "u"));
		} catch (error) {
			release.resolve();
			throw error;
		}

		return { retry, user, finish: release.resolve, readCount: () => reads };
	}

	describe(`the first read for ${heading}`, () => {
		it("moves focus to the heading on success", async () => {
			const { retry, finish, readCount } = await startRetry(success);
			finish();

			await screen.findByRole(loaded.role, { name: loaded.name }, ROUTE_RENDER_WAIT);
			expect(retry.isConnected).toBe(false);
			const destination = screen.getByRole("heading", { name: heading });
			await waitFor(() => expect(document.activeElement).toBe(destination), ROUTE_RENDER_WAIT);
			expect(readCount()).toBe(attempts + 1);
		});

		it("keeps Retry focused during a background refetch and moves focus on success", async () => {
			const { retry, finish, readCount } = await startRetry(success, true);
			finish();

			await screen.findByRole(loaded.role, { name: loaded.name }, ROUTE_RENDER_WAIT);
			expect(retry.isConnected).toBe(false);
			const destination = screen.getByRole("heading", { name: heading });
			await waitFor(() => expect(document.activeElement).toBe(destination), ROUTE_RENDER_WAIT);
			expect(readCount()).toBe(attempts + 1);
		});

		it("keeps focus on Retry after another failure", async () => {
			const nextReason = "The service is busy.";
			const { retry, finish, readCount } = await startRetry(() => unavailable(nextReason));
			finish();

			// Retry starts a read that the client retries, as it retried the first: one render waits for
			// every attempt.
			await screen.findByText(new RegExp(nextReason, "u"), undefined, ROUTE_RENDER_WAIT);
			expect(screen.getByRole("button", { name: named("Retry") })).toBe(retry);
			expect(retry.hasAttribute("aria-disabled")).toBe(false);
			expect(document.activeElement).toBe(retry);
			expect(readCount()).toBe(2 * attempts);
		});

		it("leaves focus where the reader moved it", async () => {
			const { retry, user, finish, readCount } = await startRetry(success);
			try {
				await user.tab({ shift: true });
			} finally {
				finish();
			}
			const otherControl = document.activeElement;
			expect(otherControl).not.toBe(retry);
			expect(otherControl).not.toBe(document.body);

			await screen.findByRole(loaded.role, { name: loaded.name }, ROUTE_RENDER_WAIT);
			expect(retry.isConnected).toBe(false);
			await waitFor(() => expect(document.activeElement).toBe(otherControl), ROUTE_RENDER_WAIT);
			expect(readCount()).toBe(attempts + 1);
		});

		it("offers no Retry when the read is refused", async () => {
			prepare();
			let reads = 0;
			server.use(
				http.get(endpoint, () => {
					reads += 1;
					return HttpResponse.json({ status: 403 }, { status: 403 });
				}),
			);
			renderRouteAt(path, testQueryClient({ retry: retryQuery }));

			await screen.findByText(refusalTitle, undefined, ROUTE_RENDER_WAIT);
			expect(screen.queryByRole("button", { name: named("Retry") })).toBeNull();
			expect(screen.queryByRole(loaded.role, { name: loaded.name })).toBeNull();
			expect(reads).toBe(1);
		});
	});
}
