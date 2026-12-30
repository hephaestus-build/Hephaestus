import { act, cleanup, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import {
	publication,
	publicUsageOptions,
	publicUsagePolicyOptions,
} from "@/areas/operations/hooks/use-public-usage-published";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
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

	it("drops the figures of an earlier visit when the page is off now", async () => {
		server.use(unauthenticatedUser);
		const figures = serve("get", "*/public/usage", ok(usage));
		const client = renderRouteAt("/usage");
		await screen.findByText("18,412", undefined, ROUTE_RENDER_WAIT);
		const refresh = async () =>
			act(async () => client.invalidateQueries({ queryKey: publicUsageOptions().queryKey }));
		figures.answer = failed(404);
		await refresh();
		await screen.findByText("This server does not publish its figures.");
		expect(screen.queryByText("18,412")).toBeNull();

		figures.answer = failed(503);
		await refresh();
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
