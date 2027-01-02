import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ROUTE_RENDER_WAIT, loadRouteCode, renderRouteAtWithRouter } from "@/test/router-harness";
import { failed, ok, serve } from "@/test/serve";

const SETUP = "/github/installations/4242/setup";

beforeAll(
	async () => loadRouteCode(SETUP, "/w/acme/admin/integrations"),
	ROUTE_RENDER_WAIT.timeout,
);

const ROLES: Record<string, "ADMIN" | "MEMBER" | "OWNER"> = {
	acme: "OWNER",
	research: "ADMIN",
	course: "MEMBER",
	closed: "OWNER",
};

/** The workspaces of the person: an owner, an admin and a member, and a suspended one that they own. */
function serveWorkspaces() {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("acme", { displayName: "Acme" }),
				workspaceListItem("research", { id: 2, displayName: "Acme Research" }),
				workspaceListItem("course", { id: 3, displayName: "Course" }),
				workspaceListItem("closed", { id: 4, displayName: "Closed", status: "SUSPENDED" }),
			]),
		),
		// The Integrations page, where a connected installation leads.
		http.get("*/workspaces/:workspaceSlug", ({ params }) =>
			HttpResponse.json(workspaceListItem(String(params.workspaceSlug))),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/connections", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/members/me", ({ params }) => {
			const role = ROLES[String(params.workspaceSlug)];
			return role === undefined
				? HttpResponse.json({ status: 403 }, { status: 403 })
				: HttpResponse.json(ownMembership(role));
		}),
	);
}

const serveClaim = (answer = ok({ workspaceSlug: "research" })) =>
	serve("post", "*/github-installations/:installationId/claim", answer);

describe("GitHub App setup page", () => {
	beforeEach(serveWorkspaces);

	it("offers the active workspaces that the person administers, and sends nothing before a choice", async () => {
		const claim = serveClaim();
		renderRouteAtWithRouter(`${SETUP}?code=one-time`);

		await screen.findByRole("radio", { name: "Acme" }, ROUTE_RENDER_WAIT);
		expect(screen.getAllByRole("radio")).toHaveLength(2);
		screen.getByRole("radio", { name: "Acme Research" });
		expect(screen.queryByRole("radio", { name: "Course" })).toBeNull();
		expect(screen.queryByRole("radio", { name: "Closed" })).toBeNull();
		expect(screen.getByRole("button", { name: "Connect" })).toHaveProperty("disabled", true);
		expect(claim.requests).toHaveLength(0);
	});

	it("goes the whole way: from GitHub's return, over the choice and the wait, to the Integrations of the workspace", async () => {
		const answer = deferred();
		const claim = serveClaim(async () => {
			await answer.promise;
			return HttpResponse.json({ workspaceSlug: "research" });
		});
		const { router } = renderRouteAtWithRouter(`${SETUP}?code=one-time`);
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("radio", { name: "Acme Research" }, ROUTE_RENDER_WAIT),
		);
		await user.click(screen.getByRole("button", { name: "Connect" }));

		// The wait: the choice is fixed, and a second press sends nothing.
		const waiting = await screen.findByRole("button", { name: "Connecting…" });
		expect(screen.getByRole("radio", { name: "Acme" }).matches(":disabled")).toBe(true);
		await user.click(waiting);
		expect(claim.requests.map(({ url, body }) => ({ path: url.pathname, body }))).toStrictEqual([
			{
				path: "/api/github-installations/4242/claim",
				body: { code: "one-time", workspaceSlug: "research" },
			},
		]);
		expect(router.state.location.pathname).toBe(SETUP);

		answer.resolve();
		await screen.findByRole("heading", { level: 1, name: "Integrations" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/research/admin/integrations");
		expect(claim.requests).toHaveLength(1);
	});

	it("keeps the choice after a refusal, says the server's reason, and sends a new try", async () => {
		const claim = serveClaim(
			failed(403, { detail: "You can connect GitHub only to a workspace that you administer." }),
		);
		const { router } = renderRouteAtWithRouter(`${SETUP}?code=one-time`);
		const user = userEvent.setup();

		await user.click(await screen.findByRole("radio", { name: "Acme" }, ROUTE_RENDER_WAIT));
		await user.click(screen.getByRole("button", { name: "Connect" }));

		await screen.findByText(/You can connect GitHub only to a workspace that you administer\./u);
		expect(
			screen.getByRole("link", { name: "connect GitHub from Integrations" }).getAttribute("href"),
		).toBe("/w/acme/admin/integrations");
		expect(router.state.location.pathname).toBe(SETUP);

		claim.answer = ok({ workspaceSlug: "research" });
		await user.click(screen.getByRole("radio", { name: "Acme Research" }));
		await user.click(screen.getByRole("button", { name: "Connect" }));
		await waitFor(() => {
			expect(router.state.location.pathname).toBe("/w/research/admin/integrations");
		}, ROUTE_RENDER_WAIT);
		expect(claim.requests.map(({ body }) => body)).toStrictEqual([
			{ code: "one-time", workspaceSlug: "acme" },
			{ code: "one-time", workspaceSlug: "research" },
		]);
	});

	it("tells a person who administers no workspace who can connect GitHub", async () => {
		const claim = serveClaim();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
		);
		renderRouteAtWithRouter(`${SETUP}?code=one-time`);

		await screen.findByText(/You administer no workspace\./u, undefined, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("link", { name: "Create workspace" }).getAttribute("href")).toBe(
			"/workspaces/new",
		);
		expect(screen.queryByRole("button", { name: "Connect" })).toBeNull();
		expect(claim.requests).toHaveLength(0);
	});

	it("offers no workspace while a role cannot be read, and reads it again on Retry", async () => {
		const role = serve("get", "*/workspaces/research/members/me", failed(503));
		renderRouteAtWithRouter(`${SETUP}?code=one-time`);

		await screen.findByText("Couldn’t load your workspaces", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("radio")).toBeNull();

		role.answer = ok(ownMembership("ADMIN"));
		await userEvent.setup().click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("radio", { name: "Acme Research" });
	});

	it("asks a signed-out person to sign in and reads nothing of theirs", async () => {
		const claim = serveClaim();
		const list = serve("get", "*/workspaces", ok([]));
		server.use(unauthenticatedUser);
		renderRouteAtWithRouter(`${SETUP}?code=one-time`);

		await screen.findByRole("button", { name: "Sign in" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("radio")).toBeNull();
		expect(list.requests).toHaveLength(0);
		expect(claim.requests).toHaveLength(0);
	});

	it("says that the link is incomplete without GitHub's code", async () => {
		const list = serve("get", "*/workspaces", ok([]));
		renderRouteAtWithRouter(SETUP);

		await screen.findByText("This link is incomplete", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Connect" })).toBeNull();
		expect(list.requests).toHaveLength(0);
	});
});
