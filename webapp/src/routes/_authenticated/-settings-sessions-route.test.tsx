import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { problemType } from "@/lib/problem-detail";
import { sessions } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings"), ROUTE_RENDER_WAIT.timeout);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

async function sessionsRegion(): Promise<HTMLElement> {
	return screen.findByRole("region", { name: "Active sessions" }, ROUTE_RENDER_WAIT);
}

describe("active sessions on the settings page", () => {
	it("lists every session the server returns", async () => {
		renderRouteAt("/settings");
		const region = await sessionsRegion();

		await within(region).findByRole("listitem", { name: "Chrome 124 on macOS" }, ROUTE_RENDER_WAIT);
		expect(within(region).getAllByRole("listitem")).toHaveLength(sessions.length);
	});

	it("revokes one session and reads the list again", async () => {
		const revoked: string[] = [];
		server.use(
			http.get("*/user/sessions", () => HttpResponse.json(sessions), { once: true }),
			http.get("*/user/sessions", () =>
				HttpResponse.json(sessions.filter((s) => s.sessionId !== "sess-other-002")),
			),
			http.delete("*/user/sessions/:sessionId", ({ params }) => {
				revoked.push(String(params.sessionId));
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/settings");
		const region = await sessionsRegion();
		const row = await within(region).findByRole(
			"listitem",
			{ name: "Firefox 126 on Ubuntu" },
			ROUTE_RENDER_WAIT,
		);

		fireEvent.click(within(row).getByRole("button", { name: "Sign out Firefox 126 on Ubuntu" }));

		await waitFor(() =>
			expect(within(region).queryByRole("listitem", { name: "Firefox 126 on Ubuntu" })).toBeNull(),
		);
		expect(revoked).toStrictEqual(["sess-other-002"]);
		expect(within(region).getAllByRole("listitem")).toHaveLength(sessions.length - 1);
	});

	it("holds only the revoked row while the request is in flight", async () => {
		const deletion = deferred();
		server.use(
			http.delete("*/user/sessions/:sessionId", async () => {
				await deletion.promise;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/settings");
		const region = await sessionsRegion();
		const clicked = within(
			await within(region).findByRole(
				"listitem",
				{ name: "Firefox 126 on Ubuntu" },
				ROUTE_RENDER_WAIT,
			),
		).getByRole<HTMLButtonElement>("button", { name: "Sign out Firefox 126 on Ubuntu" });
		const other = within(
			within(region).getByRole("listitem", { name: "Mobile Safari on iOS 18" }),
		).getByRole<HTMLButtonElement>("button", { name: "Sign out Mobile Safari on iOS 18" });

		fireEvent.click(clicked);

		await waitFor(() => expect(clicked.getAttribute("aria-disabled")).toBe("true"));
		expect(other.disabled).toBe(false);
		deletion.resolve();
	});

	it("signs out every other session and reads the list again", async () => {
		let signedOutOthers = false;
		server.use(
			http.get("*/user/sessions", () => HttpResponse.json(sessions), { once: true }),
			http.get("*/user/sessions", () => HttpResponse.json(sessions.filter((s) => s.current))),
			http.delete("*/user/sessions", () => {
				signedOutOthers = true;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/settings");
		const region = await sessionsRegion();

		fireEvent.click(
			await within(region).findByRole(
				"button",
				{ name: "Sign out 3 other sessions" },
				ROUTE_RENDER_WAIT,
			),
		);
		fireEvent.click(await screen.findByRole("button", { name: "Sign out other sessions" }));

		await waitFor(() => expect(within(region).getAllByRole("listitem")).toHaveLength(1));
		expect(signedOutOthers).toBe(true);
	});

	it("asks for a fresh sign-in instead of reporting a failure when signing out others needs one", async () => {
		server.use(
			http.delete("*/user/sessions", () =>
				HttpResponse.json(
					{
						status: 403,
						title: "Confirm access",
						detail: "This action requires a recent sign-in.",
						type: problemType("step-up-required"),
						maxAgeSeconds: 300,
					},
					{ status: 403 },
				),
			),
		);
		renderRouteAt("/settings");
		const region = await sessionsRegion();

		fireEvent.click(
			await within(region).findByRole(
				"button",
				{ name: "Sign out 3 other sessions" },
				ROUTE_RENDER_WAIT,
			),
		);
		fireEvent.click(await screen.findByRole("button", { name: "Sign out other sessions" }));

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByText(/could not sign out your other sessions/u)).toBeNull();
		// The open dialog makes the page behind it inert, so the rows are read as hidden ones.
		expect(within(region).getAllByRole("listitem", { hidden: true })).toHaveLength(sessions.length);
	});

	it("asks to confirm access when signing out one other session needs a recent sign-in", async () => {
		server.use(
			http.delete("*/user/sessions/:sessionId", () =>
				HttpResponse.json(
					{
						status: 403,
						title: "Confirm access",
						detail: "This action requires a recent sign-in.",
						type: problemType("step-up-required"),
						maxAgeSeconds: 300,
					},
					{ status: 403 },
				),
			),
		);
		renderRouteAt("/settings");
		const region = await sessionsRegion();
		const row = await within(region).findByRole(
			"listitem",
			{ name: "Firefox 126 on Ubuntu" },
			ROUTE_RENDER_WAIT,
		);

		fireEvent.click(within(row).getByRole("button", { name: "Sign out Firefox 126 on Ubuntu" }));

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByText(/could not sign out that session/u)).toBeNull();
		expect(within(region).getAllByRole("listitem", { hidden: true })).toHaveLength(sessions.length);
	});

	it("offers a retry when the list fails to load, and the retry reads it again", async () => {
		server.use(
			http.get("*/user/sessions", () => new HttpResponse(null, { status: 500 }), { once: true }),
		);
		renderRouteAt("/settings");
		const region = await sessionsRegion();
		const alert = await within(region).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(alert.textContent).toContain("We could not load your sessions");

		fireEvent.click(within(alert).getByRole("button", { name: "Retry" }));

		await within(region).findByRole("listitem", { name: "Chrome 124 on macOS" });
	});
});
