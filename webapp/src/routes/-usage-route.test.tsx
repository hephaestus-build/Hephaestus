import { defaultScheduler, notifyManager, type QueryClient } from "@tanstack/react-query";
import { act, cleanup, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it } from "vitest";

import environment from "@/environment";
import { queryOperationId } from "@/lib/query-operation-id";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import {
	publication,
	publicUsageOptions,
	publicUsagePolicyOptions,
} from "@/modules/operations/installation/use-public-usage-published";
import { deferred } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAt,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
import { failed, ok, serve } from "@/test/serve";

beforeAll(async () => loadRouteCode("/usage", "/about", "/privacy"), ROUTE_RENDER_WAIT.timeout);

const usage = { figures: { workspaces: 40, reviewedPeople: 1234, reviewedWork: 18_412 } };

/** The tab becomes visible again and reads the notice of the last restore. */
async function readNoticeAgain(client: QueryClient) {
	return client.invalidateQueries({
		predicate: ({ queryKey }) => queryOperationId(queryKey) === "getRestoreNotice",
	});
}

function publishedDocument() {
	const client = testQueryClient();
	client.setQueryData(publication.queryKey, { published: true, started: 0, confirmed: 0 });
	return client;
}

describe("Statistics", () => {
	beforeEach(() => {
		serve("get", "*/workspaces", ok([]));
	});

	it("shows the current totals to a signed-out reader", async () => {
		server.use(
			unauthenticatedUser,
			http.get("*/public/usage", () => HttpResponse.json(usage)),
		);
		renderRouteAt("/usage");

		await screen.findByText("18,412", undefined, ROUTE_RENDER_WAIT);
	});

	it("shows no total when the server sends none", async () => {
		server.use(
			unauthenticatedUser,
			http.get("*/public/usage", () => HttpResponse.json({})),
		);
		renderRouteAt("/usage");

		await screen.findByText(/Not enough activity yet/u, undefined, ROUTE_RENDER_WAIT);
	});

	it("says the server does not publish its figures while the page is off", async () => {
		server.use(unauthenticatedUser);
		renderRouteAt("/usage");

		await screen.findByText(
			"This server does not publish its figures.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
	});

	it("keeps withdrawn totals hidden when a 503 follows a 404 before React renders", async () => {
		server.use(unauthenticatedUser);
		const figures = serve("get", "*/public/usage", ok(usage));
		const client = renderRouteAt("/usage");
		await screen.findByText("18,412", undefined, ROUTE_RENDER_WAIT);
		const { queryKey } = publicUsageOptions();
		const pending: (() => void)[] = [];
		notifyManager.setScheduler((notify) => {
			pending.push(notify);
		});
		try {
			figures.answer = failed(404);
			await client.invalidateQueries({ queryKey });
			expect(client.getQueryState(queryKey)?.error).toMatchObject({ status: 404 });
			// Session recovery can refresh every active query before the first notification.
			figures.answer = failed(503);
			await client.invalidateQueries();
			expect(client.getQueryState(queryKey)?.error).toMatchObject({ status: 503 });
			expect(client.getQueryData(queryKey)).toBeUndefined();
		} finally {
			notifyManager.setScheduler(defaultScheduler);
			act(() => {
				for (const notify of pending) {
					notify();
				}
			});
		}
		await screen.findByText("We could not load the figures");
		expect(screen.queryByText("18,412")).toBeNull();
		expect(screen.queryByRole("link", { name: "Statistics" })).toBeNull();
		expect(figures.requests).toHaveLength(3);
	});

	it("drops the footer link when this visit finds the page off, and shows it when the figures load", async () => {
		// The page loaded while the server published its figures.
		const queryClient = publishedDocument();
		server.use(
			unauthenticatedUser,
			http.get("*/public/usage", () =>
				HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
			),
		);
		renderRouteAt("/usage", queryClient);
		await screen.findByText(
			"This server does not publish its figures.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		await waitFor(() => expect(screen.queryByRole("link", { name: "Statistics" })).toBeNull());
		cleanup();

		server.use(http.get("*/public/usage", () => HttpResponse.json(usage)));
		renderRouteAt("/usage", queryClient);
		await screen.findByRole("link", { name: "Statistics" }, ROUTE_RENDER_WAIT);
	});

	it("uses the document setting in the footer without reading the policy or figures", async () => {
		const client = publishedDocument();
		server.use(
			unauthenticatedUser,
			http.get("*/legal-overrides/privacy.md", () => HttpResponse.text("Privacy notice.")),
		);
		const figures = serve("get", "*/public/usage", ok(usage));
		const policy = serve("get", "*/admin/settings/public-usage", ok({ allowed: false }));
		renderRouteAt("/privacy", client);
		await screen.findByRole("link", { name: "Statistics" }, ROUTE_RENDER_WAIT);
		await act(async () => client.invalidateQueries());
		expect(figures.requests).toHaveLength(0);
		expect(policy.requests).toHaveLength(0);
	});

	it("keeps the link off when a policy read finishes after a newer public 404", async () => {
		const delayed = deferred<Response>();
		const policy = serve("get", "*/admin/settings/public-usage", async () => delayed.promise);
		const figures = serve("get", "*/public/usage", failed(404));
		const client = publishedDocument();
		const older = client.query(publicUsagePolicyOptions());
		await waitFor(() => expect(policy.requests).toHaveLength(1));
		await expect(client.query(publicUsageOptions())).rejects.toMatchObject({ status: 404 });
		delayed.resolve(HttpResponse.json({ allowed: true }));
		await older;
		renderRouteAt("/about", client);
		await screen.findByText("Who makes Hephaestus", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: "Statistics" })).toBeNull();
		expect(figures.requests).toHaveLength(1);
		expect(policy.requests).toHaveLength(1);
	});

	it("keeps the link on when a public 404 arrives after a newer policy read", async () => {
		const delayed = deferred<Response>();
		const figures = serve("get", "*/public/usage", async () => delayed.promise);
		const policy = serve("get", "*/admin/settings/public-usage", ok({ allowed: true }));
		const client = testQueryClient();
		const older = client.query(publicUsageOptions());
		await waitFor(() => expect(figures.requests).toHaveLength(1));
		await client.query(publicUsagePolicyOptions());
		delayed.resolve(HttpResponse.json({ status: 404 }, { status: 404 }));
		await expect(older).rejects.toMatchObject({ status: 404 });
		renderRouteAt("/about", client);
		await screen.findByRole("link", { name: "Statistics" }, ROUTE_RENDER_WAIT);
		expect(figures.requests).toHaveLength(1);
		expect(policy.requests).toHaveLength(1);
	});

	it("withholds a late public success after the policy turned off", async () => {
		const delayed = deferred<Response>();
		const figures = serve("get", "*/public/usage", async () => delayed.promise);
		const policy = serve("get", "*/admin/settings/public-usage", ok({ allowed: false }));
		const client = publishedDocument();
		server.use(unauthenticatedUser);
		renderRouteAt("/usage", client);
		await screen.findByRole("link", { name: "Statistics" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(figures.requests).toHaveLength(1));
		await act(async () => {
			await client.query(publicUsagePolicyOptions());
		});
		delayed.resolve(HttpResponse.json(usage));
		await screen.findByText("This server does not publish its figures.");
		await waitFor(() => expect(client.isFetching()).toBe(0));
		expect(screen.queryByText("18,412")).toBeNull();
		expect(screen.queryByRole("link", { name: "Statistics" })).toBeNull();
		expect(policy.requests).toHaveLength(1);
		expect(figures.requests).toHaveLength(1);
	});

	it.each(["before", "after", "on cancellation"] as const)(
		"withdraws cached totals on public read failure (%s)",
		async (order) => {
			const client = testQueryClient();
			const figures = serve("get", "*/public/usage", ok(usage));
			await client.query(publicUsageOptions());
			const off = deferred<Response>();
			const policy = serve("get", "*/admin/settings/public-usage", async () => off.promise);
			const older = client.query(publicUsagePolicyOptions());
			await waitFor(() => expect(policy.requests).toHaveLength(1));
			const failure = deferred<Response>();
			figures.answer = async () => failure.promise;
			const newer = client.query(publicUsageOptions());
			await waitFor(() => expect(figures.requests).toHaveLength(2));
			async function withdraw() {
				off.resolve(HttpResponse.json({ allowed: false }));
				await older;
				expect(client.getQueryData(publicUsageOptions().queryKey)).toBeUndefined();
			}
			async function fail() {
				failure.resolve(HttpResponse.json({ status: 503 }, { status: 503 }));
				await expect(newer).rejects.toMatchObject({ status: 503 });
			}
			async function cancel() {
				await client.cancelQueries({ queryKey: publicUsageOptions().queryKey });
				await expect(newer).rejects.toThrow("CancelledError");
				failure.resolve(HttpResponse.json(usage));
			}
			const steps = {
				before: [fail, withdraw],
				after: [withdraw, fail],
				"on cancellation": [withdraw, cancel],
			};
			for (const step of steps[order]) {
				await step();
			}
			policy.answer = ok({ allowed: true });
			await client.query(publicUsagePolicyOptions());
			figures.answer = failed(503);
			renderRouteAt("/usage", client);
			await screen.findByText("We could not load the figures");
			expect(screen.queryByText("18,412")).toBeNull();
			expect(figures.requests).toHaveLength(3);
			expect(policy.requests).toHaveLength(2);
		},
	);

	it("accepts a newer public success after an older policy withdrawal", async () => {
		const client = testQueryClient();
		const off = deferred<Response>();
		const policy = serve("get", "*/admin/settings/public-usage", async () => off.promise);
		const older = client.query(publicUsagePolicyOptions());
		await waitFor(() => expect(policy.requests).toHaveLength(1));
		const totals = deferred<Response>();
		const figures = serve("get", "*/public/usage", async () => totals.promise);
		renderRouteAt("/usage", client);
		await waitFor(() => expect(figures.requests).toHaveLength(1));
		await act(async () => {
			off.resolve(HttpResponse.json({ allowed: false }));
			await older;
		});
		totals.resolve(HttpResponse.json(usage));
		await screen.findByText("18,412");
		expect(figures.requests).toHaveLength(1);
	});

	describe("after a restore", () => {
		const seed = environment.publicUsage;
		afterEach(() => {
			environment.publicUsage = seed;
			sessionStorage.clear();
		});
		it("keeps the active totals while the restore refreshes them without claiming withdrawal", async () => {
			const notices = serve(
				"get",
				"*/user/restore-notice",
				() => new HttpResponse(null, { status: 204 }),
			);
			const figures = serve("get", "*/public/usage", ok(usage));
			const client = renderRouteAt("/usage");
			await screen.findByText("18,412", undefined, ROUTE_RENDER_WAIT);
			await waitFor(() => expect(notices.requests).toHaveLength(1));
			const refresh = deferred<Response>();
			figures.answer = async () => refresh.promise;
			notices.answer = ok({
				restoredAt: "2026-12-08T10:00:00Z",
				restorePoint: "2026-12-07T23:00:00Z",
				dismissed: true,
			});
			await act(async () => readNoticeAgain(client));
			await waitFor(() => expect(figures.requests).toHaveLength(2));
			expect(screen.queryByText("This server does not publish its figures.")).toBeNull();
			screen.getByText("18,412");
			refresh.resolve(HttpResponse.json({ status: 404 }, { status: 404 }));
			await screen.findByText("This server does not publish its figures.");
			expect(screen.queryByText("18,412")).toBeNull();
			expect(figures.requests).toHaveLength(2);
		});

		it.each([true, false])(
			"drops the document setting %s and waits for a new answer",
			async (published) => {
				environment.publicUsage = published;
				const notices = serve(
					"get",
					"*/user/restore-notice",
					() => new HttpResponse(null, { status: 204 }),
				);
				const policy = serve("get", "*/admin/settings/public-usage", ok({ allowed: !published }));
				const figures = serve("get", "*/public/usage", ok(usage));
				const client = renderRouteAt("/about");
				await screen.findByText("Who makes Hephaestus", undefined, ROUTE_RENDER_WAIT);
				await waitFor(() => expect(notices.requests).toHaveLength(1));
				expect(screen.queryAllByRole("link", { name: "Statistics" })).toHaveLength(
					Number(published),
				);
				await act(async () => {
					await client.query(publicUsagePolicyOptions());
				});
				await waitFor(() =>
					expect(screen.queryAllByRole("link", { name: "Statistics" })).toHaveLength(
						Number(!published),
					),
				);
				notices.answer = ok({
					restoredAt: "2026-12-08T10:00:00Z",
					restorePoint: "2026-12-07T23:00:00Z",
					dismissed: true,
				});
				await act(async () => readNoticeAgain(client));
				await waitFor(() =>
					expect(client.getQueryData(publicUsagePolicyOptions().queryKey)).toBeUndefined(),
				);
				await waitFor(() => expect(screen.queryByRole("link", { name: "Statistics" })).toBeNull());
				expect(policy.requests).toHaveLength(1);
				expect(figures.requests).toHaveLength(0);
				policy.answer = ok({ allowed: true });
				await act(async () => {
					await client.query(publicUsagePolicyOptions());
				});
				await screen.findByRole("link", { name: "Statistics" });
			},
		);
	});

	it("does not publish cached figures again when the refresh fails", async () => {
		const figures = serve("get", "*/public/usage", ok(usage));
		const policy = serve("get", "*/admin/settings/public-usage", ok({ allowed: false }));
		const { router, queryClient } = renderRouteAtWithRouter("/usage");
		await screen.findByText("18,412", undefined, ROUTE_RENDER_WAIT);
		await act(async () => router.navigate({ to: "/about" }));
		await screen.findByRole("link", { name: "Statistics" });
		await act(async () => {
			await queryClient.query(publicUsagePolicyOptions());
		});
		await waitFor(() => expect(screen.queryByRole("link", { name: "Statistics" })).toBeNull());
		figures.answer = failed(503);
		await act(async () => queryClient.invalidateQueries());
		await act(async () => router.navigate({ to: "/usage" }));
		await waitFor(() => expect(figures.requests).toHaveLength(2));
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(screen.queryByText("18,412")).toBeNull();
		await screen.findByText("We could not load the figures");
		await act(async () => router.navigate({ to: "/about" }));
		await screen.findByText("Who makes Hephaestus");
		expect(screen.queryByRole("link", { name: "Statistics" })).toBeNull();
		// Enabling the link again supplies no new figures.
		policy.answer = ok({ allowed: true });
		await act(async () => {
			await queryClient.query(publicUsagePolicyOptions());
		});
		await screen.findByRole("link", { name: "Statistics" });
		await act(async () => router.navigate({ to: "/usage" }));
		await screen.findByText("We could not load the figures");
		expect(screen.queryByText("18,412")).toBeNull();
		expect(policy.requests).toHaveLength(2);
		expect(figures.requests).toHaveLength(3);
	});
});
