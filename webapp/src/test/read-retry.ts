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
	loaded: { role: "heading" | "switch"; name: string };
	refusalTitle: string;
	prepare: () => void;
	success: () => Response;
}

function unavailable(detail: string) {
	return HttpResponse.json({ status: 503, detail }, { status: 503 });
}

export function testReadRetry(fixture: ReadRetryFixture) {
	const { path, endpoint, heading, loaded, refusalTitle, prepare, success } = fixture;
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

		const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		screen.getByText(new RegExp(firstReason, "u"));
		expect(reads).toBe(attempts);
		retry.focus();

		try {
			if (background) {
				void client.refetchQueries({
					type: "active",
					predicate: (query) => query.state.status === "error",
				});
			} else {
				await user.keyboard("{Enter}");
			}
			await waitFor(() => expect(reads).toBe(attempts + 1));
			await waitFor(() => expect(retry.getAttribute("aria-disabled")).toBe("true"));
			expect(screen.getByRole("button", { name: "Retrying…" })).toBe(retry);
			expect(document.activeElement).toBe(retry);
			screen.getByText(new RegExp(firstReason, "u"));

			await user.keyboard("{Enter}");
			expect(reads).toBe(attempts + 1);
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

			await screen.findByRole(loaded.role, { name: loaded.name });
			expect(retry.isConnected).toBe(false);
			const destination = screen.getByRole("heading", { name: heading });
			await waitFor(() => expect(document.activeElement).toBe(destination));
			expect(readCount()).toBe(attempts + 1);
		});

		it("keeps Retry focused during a background refetch and moves focus on success", async () => {
			const { retry, finish, readCount } = await startRetry(success, true);
			finish();

			await screen.findByRole(loaded.role, { name: loaded.name });
			expect(retry.isConnected).toBe(false);
			const destination = screen.getByRole("heading", { name: heading });
			await waitFor(() => expect(document.activeElement).toBe(destination));
			expect(readCount()).toBe(attempts + 1);
		});

		it("keeps focus on Retry after another failure", async () => {
			const nextReason = "The service is busy.";
			const { retry, finish, readCount } = await startRetry(() => unavailable(nextReason));
			finish();

			await screen.findByText(new RegExp(nextReason, "u"));
			expect(screen.getByRole("button", { name: "Retry" })).toBe(retry);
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

			await screen.findByRole(loaded.role, { name: loaded.name });
			expect(retry.isConnected).toBe(false);
			await waitFor(() => expect(document.activeElement).toBe(otherControl));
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
			expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
			expect(screen.queryByRole(loaded.role, { name: loaded.name })).toBeNull();
			expect(reads).toBe(1);
		});
	});
}
