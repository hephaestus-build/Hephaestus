import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { problemType } from "@/lib/problem-detail";
import { sessions } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { type Deferred, deferred, nextFrame } from "@/test/async";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings/security"), ROUTE_RENDER_WAIT.timeout);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

async function sessionsRegion(): Promise<HTMLElement> {
	return screen.findByRole("region", { name: "Sessions" }, ROUTE_RENDER_WAIT);
}

describe("active sessions on the settings page", () => {
	it("lists every session the server returns", async () => {
		renderRouteAt("/settings/security");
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
		renderRouteAt("/settings/security");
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
		renderRouteAt("/settings/security");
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

	it("keeps holding the first row while a second revoke is in flight", async () => {
		const deletions = new Map<string, Deferred<void>>();
		server.use(
			http.delete("*/user/sessions/:sessionId", async ({ params }) => {
				const deletion = deferred();
				deletions.set(String(params.sessionId), deletion);
				await deletion.promise;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/settings/security");
		const region = await sessionsRegion();
		// A row's button reads "Signing out …" while its request runs.
		const signOut = (name: string) =>
			within(within(region).getByRole("listitem", { name })).getByRole("button", {
				name: /^Sign(?:ing)? out /u,
			});
		await within(region).findByRole(
			"listitem",
			{ name: "Firefox 126 on Ubuntu" },
			ROUTE_RENDER_WAIT,
		);

		fireEvent.click(signOut("Firefox 126 on Ubuntu"));
		await waitFor(() => expect(deletions.has("sess-other-002")).toBe(true));
		fireEvent.click(signOut("Mobile Safari on iOS 18"));
		await waitFor(() => expect(deletions.size).toBe(2));

		await waitFor(() =>
			expect(signOut("Mobile Safari on iOS 18").getAttribute("aria-disabled")).toBe("true"),
		);
		expect(signOut("Firefox 126 on Ubuntu").getAttribute("aria-disabled")).toBe("true");
		for (const deletion of deletions.values()) {
			deletion.resolve();
		}
	});

	it("keeps the loaded sessions when a revoke fails and the list cannot be read again", async () => {
		let rereads = 0;
		server.use(
			http.get("*/user/sessions", () => HttpResponse.json(sessions), { once: true }),
			http.get("*/user/sessions", () => {
				rereads += 1;
				return HttpResponse.json({ status: 503 }, { status: 503 });
			}),
			http.delete("*/user/sessions/:sessionId", () =>
				HttpResponse.json({ status: 500 }, { status: 500 }),
			),
		);
		renderRouteAt("/settings/security");
		const region = await sessionsRegion();
		const row = await within(region).findByRole(
			"listitem",
			{ name: "Firefox 126 on Ubuntu" },
			ROUTE_RENDER_WAIT,
		);

		fireEvent.click(within(row).getByRole("button", { name: "Sign out Firefox 126 on Ubuntu" }));

		// A failed revoke reads the list again, because the session may have ended anyway.
		await waitFor(() => expect(rereads).toBeGreaterThan(0));
		await within(region).findByText("We could not refresh your sessions");
		expect(within(region).getAllByRole("listitem")).toHaveLength(sessions.length);
		expect(within(region).queryByText("We could not load your sessions")).toBeNull();
	});

	it("offers Retry beside the loaded list when the reread after a sign-out fails, and the retry reads it again", async () => {
		server.use(
			http.get("*/user/sessions", () => HttpResponse.json(sessions), { once: true }),
			http.get("*/user/sessions", () => HttpResponse.json({ status: 503 }, { status: 503 })),
			http.delete("*/user/sessions/:sessionId", () => new HttpResponse(null, { status: 204 })),
		);
		renderRouteAt("/settings/security");
		const region = await sessionsRegion();
		const row = await within(region).findByRole(
			"listitem",
			{ name: "Firefox 126 on Ubuntu" },
			ROUTE_RENDER_WAIT,
		);

		fireEvent.click(within(row).getByRole("button", { name: "Sign out Firefox 126 on Ubuntu" }));
		await within(region).findByText("We could not refresh your sessions");
		// The ended session leaves at once: the failed reread cannot bring back its Sign out.
		expect(within(region).queryByRole("listitem", { name: "Firefox 126 on Ubuntu" })).toBeNull();
		expect(within(region).getAllByRole("listitem")).toHaveLength(sessions.length - 1);

		server.use(
			http.get("*/user/sessions", () =>
				HttpResponse.json(sessions.filter((s) => s.sessionId !== "sess-other-002")),
			),
		);
		fireEvent.click(within(region).getByRole("button", { name: "Retry" }));
		await waitFor(() =>
			expect(within(region).queryByText("We could not refresh your sessions")).toBeNull(),
		);
		expect(within(region).getAllByRole("listitem")).toHaveLength(sessions.length - 1);
	});

	it("keeps an extension held through a read during its sign-out, and drops it when the sign-out ends", async () => {
		const extension = "Browser extension in Chrome on macOS";
		const extensionSignOut = deferred();
		server.use(
			http.get("*/user/sessions", () => HttpResponse.json(sessions), { once: true }),
			// A read while the extension's sign-out is out still lists it, by the same session id.
			http.get("*/user/sessions", () =>
				HttpResponse.json(sessions.filter((s) => s.sessionId !== "sess-other-002")),
			),
			http.delete("*/user/sessions/sess-extension-004", async () => {
				await extensionSignOut.promise;
				return new HttpResponse(null, { status: 204 });
			}),
			http.delete("*/user/sessions/:sessionId", () => new HttpResponse(null, { status: 204 })),
		);
		renderRouteAt("/settings/security");
		const region = await sessionsRegion();
		await within(region).findByRole("listitem", { name: extension }, ROUTE_RENDER_WAIT);
		// A row's button reads "Signing out …" while its request runs.
		const signOut = (name: string) =>
			within(within(region).getByRole("listitem", { name })).getByRole("button", {
				name: /^Sign(?:ing)? out /u,
			});

		fireEvent.click(signOut(extension));
		fireEvent.click(signOut("Firefox 126 on Ubuntu"));
		await waitFor(() =>
			expect(within(region).queryByRole("listitem", { name: "Firefox 126 on Ubuntu" })).toBeNull(),
		);
		await nextFrame();
		await nextFrame();
		expect(signOut(extension).getAttribute("aria-disabled")).toBe("true");

		server.use(
			http.get("*/user/sessions", () => HttpResponse.json({ status: 503 }, { status: 503 })),
		);
		extensionSignOut.resolve();

		await within(region).findByText("We could not refresh your sessions");
		expect(within(region).queryByRole("listitem", { name: extension })).toBeNull();
	});

	it("keeps only this device when signing out the others succeeds and the reread fails", async () => {
		server.use(
			http.get("*/user/sessions", () => HttpResponse.json(sessions), { once: true }),
			http.get("*/user/sessions", () => HttpResponse.json({ status: 503 }, { status: 503 })),
			http.delete("*/user/sessions", () => new HttpResponse(null, { status: 204 })),
		);
		renderRouteAt("/settings/security");
		const region = await sessionsRegion();
		await within(region).findByRole(
			"listitem",
			{ name: "Firefox 126 on Ubuntu" },
			ROUTE_RENDER_WAIT,
		);
		const others = sessions.filter((s) => !s.current).length;

		fireEvent.click(
			within(region).getByRole("button", { name: `Sign out ${others} other sessions` }),
		);
		fireEvent.click(await screen.findByRole("button", { name: "Sign out other sessions" }));

		await within(region).findByText("We could not refresh your sessions");
		expect(within(region).getAllByRole("listitem")).toHaveLength(
			sessions.filter((s) => s.current).length,
		);
	});

	it("says that signing out the others failed, and keeps every session, when the server ended none", async () => {
		server.use(
			http.get("*/user/sessions", () => HttpResponse.json(sessions)),
			http.delete("*/user/sessions", () =>
				HttpResponse.json(
					{ status: 503, detail: "The audit trail is unavailable. Try again in a moment." },
					{ status: 503 },
				),
			),
		);
		renderRouteAt("/settings/security");
		const region = await sessionsRegion();

		fireEvent.click(
			await within(region).findByRole(
				"button",
				{ name: "Sign out 3 other sessions" },
				ROUTE_RENDER_WAIT,
			),
		);
		fireEvent.click(await screen.findByRole("button", { name: "Sign out other sessions" }));

		await screen.findByText("We could not sign out your other sessions. Try again.");
		expect(screen.queryByText("Signed out of all other sessions")).toBeNull();
		expect(within(region).getAllByRole("listitem")).toHaveLength(sessions.length);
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
		renderRouteAt("/settings/security");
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
		renderRouteAt("/settings/security");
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
		renderRouteAt("/settings/security");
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
		renderRouteAt("/settings/security");
		const region = await sessionsRegion();
		const alert = await within(region).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(alert.textContent).toContain("We could not load your sessions");

		fireEvent.click(within(alert).getByRole("button", { name: "Retry" }));

		await within(region).findByRole("listitem", { name: "Chrome 124 on macOS" });
	});
});
