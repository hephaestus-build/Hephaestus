import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";

import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAt,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

const REQUEST_ID = "8a1f6c3e-2b47-4d55-9f0e-1c2d3e4f5a6b";
const CLIENT_CALLBACK =
	"http://127.0.0.1:53111/callback?code=abc&iss=https%3A%2F%2Fhephaestus.build";

beforeAll(async () => loadRouteCode("/mcp/authorize"), ROUTE_RENDER_WAIT.timeout);

const realLocation = window.location;

beforeEach(() => {
	// The consent page belongs to no workspace, so the account here is a member of none.
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

afterEach(() => {
	Object.defineProperty(window, "location", { configurable: true, value: realLocation });
});

/** Records every URL the page sends the browser to, so the test tab stays. */
function captureNavigation(): string[] {
	const assigned: string[] = [];
	Object.defineProperty(window, "location", {
		configurable: true,
		value: {
			origin: realLocation.origin,
			pathname: "/mcp/authorize",
			search: `?request=${REQUEST_ID}`,
			assign: (url: string) => assigned.push(url),
		},
	});
	return assigned;
}

function serveRequest(
	passkeyRequired = false,
	{
		scopes = ["practices:read"],
		currentScopes = [],
		refusal,
	}: { scopes?: string[]; currentScopes?: string[]; refusal?: string } = {},
) {
	server.use(
		http.get(`*/mcp/oauth/requests/${REQUEST_ID}`, () =>
			HttpResponse.json({
				id: REQUEST_ID,
				clientHost: "claude.ai",
				clientName: "Claude Code",
				redirectHost: "127.0.0.1",
				loopbackRedirect: true,
				workspaceSlug: "acme",
				workspaceName: "Acme",
				scopes,
				currentScopes,
				passkeyRequired,
				refusal,
			}),
		),
	);
}

class BrowserCredential {
	readonly id = "Y3JlZGVudGlhbA";
	static parseRequestOptionsFromJSON(options: unknown) {
		return options;
	}
	toJSON() {
		return { id: this.id, type: "public-key", response: {} };
	}
}

/** The browser's passkey prompt, answered by the account. */
function stubPasskeyPrompt() {
	const get = vi.fn(async () => new BrowserCredential());
	const publicKeyCredential = Object.getOwnPropertyDescriptor(globalThis, "PublicKeyCredential");
	const credentials = Object.getOwnPropertyDescriptor(navigator, "credentials");
	Object.defineProperty(globalThis, "PublicKeyCredential", {
		configurable: true,
		value: Object.assign(BrowserCredential, {
			parseCreationOptionsFromJSON: (options: unknown) => options,
		}),
	});
	Object.defineProperty(navigator, "credentials", { configurable: true, value: { get } });
	onTestFinished(() => {
		if (publicKeyCredential === undefined) {
			Reflect.deleteProperty(globalThis, "PublicKeyCredential");
		} else {
			Object.defineProperty(globalThis, "PublicKeyCredential", publicKeyCredential);
		}
		if (credentials === undefined) {
			Reflect.deleteProperty(navigator, "credentials");
		} else {
			Object.defineProperty(navigator, "credentials", credentials);
		}
	});
	return get;
}

/** The account has one passkey; records the requests in the order the server received them. */
function servePasskeyStepUp(received: unknown[], credentials = [{ id: "one", label: "Laptop" }]) {
	server.use(
		http.get("*/user/passkeys", () =>
			HttpResponse.json({
				assuranceEnforced: true,
				protectionEnabled: false,
				recoveryRequired: false,
				instanceAdminRequired: false,
				workspaceAdminRequired: false,
				verified: false,
				credentials,
			}),
		),
		http.post("*/user/passkeys/verification-options", () => {
			received.push("verification-options");
			return HttpResponse.json({
				challengeId: "ab265a5b-b502-4a23-b20b-c77e304a58c5",
				optionsJson: JSON.stringify({
					challenge: "Y2hhbGxlbmdl",
					rpId: "localhost",
					allowCredentials: [{ id: "Y3JlZGVudGlhbA", type: "public-key" }],
					userVerification: "required",
				}),
			});
		}),
		http.post("*/user/passkeys/verification", () => {
			received.push("verification");
			return new HttpResponse(null, { status: 204 });
		}),
		http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, async ({ request }) => {
			received.push("approval", await request.json());
			return HttpResponse.json({ redirectUri: CLIENT_CALLBACK });
		}),
	);
}

describe("the MCP consent route", () => {
	it("sends the browser to the client with the answer once the account allows it", async () => {
		serveRequest();
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, () =>
				HttpResponse.json({ redirectUri: CLIENT_CALLBACK }),
			),
		);
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		const allow = await screen.findByRole("button", { name: "Allow" }, ROUTE_RENDER_WAIT);
		const assigned = captureNavigation();

		fireEvent.click(allow);

		await waitFor(() => expect(assigned).toStrictEqual([CLIENT_CALLBACK]));
	});

	it("marks a new permission without copying an unrequested one to the new connection", async () => {
		serveRequest(false, { scopes: ["practices:publish"], currentScopes: ["practices:read"] });
		const received: unknown[] = [];
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, async ({ request }) => {
				received.push(await request.json());
				return HttpResponse.json({ redirectUri: CLIENT_CALLBACK });
			}),
		);
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		const allow = await screen.findByRole("button", { name: "Allow" }, ROUTE_RENDER_WAIT);
		expect(screen.getByText("New")).not.toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Details about this connection" }));
		await screen.findByText(/Your other connections keep their permissions/u);
		expect(screen.queryByRole("checkbox", { name: /Read practices/u })).toBeNull();
		expect(
			screen
				.getByRole("checkbox", { name: "Publish and use practice versions New" })
				.getAttribute("aria-checked"),
		).toBe("true");
		const assigned = captureNavigation();
		fireEvent.click(allow);
		await waitFor(() => expect(assigned).toStrictEqual([CLIENT_CALLBACK]));
		expect(received).toStrictEqual([{ scopes: ["practices:publish"] }]);
	});

	it("shows included read access without adding a scope to a write-only request", async () => {
		serveRequest(false, { scopes: ["practices:write"] });
		const received: unknown[] = [];
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, async ({ request }) => {
				received.push(await request.json());
				return HttpResponse.json({ redirectUri: CLIENT_CALLBACK });
			}),
		);
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		const allow = await screen.findByRole("button", { name: "Allow" }, ROUTE_RENDER_WAIT);
		expect(screen.getByText(/Included with Change practices/u)).not.toBeNull();
		const assigned = captureNavigation();
		fireEvent.click(allow);
		await waitFor(() => expect(assigned).toStrictEqual([CLIENT_CALLBACK]));
		expect(received).toStrictEqual([{ scopes: ["practices:write"] }]);
	});

	it("can grant draft changes without publishing", async () => {
		serveRequest(false, { scopes: ["practices:read", "practices:write", "practices:publish"] });
		const received: unknown[] = [];
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, async ({ request }) => {
				received.push(await request.json());
				return HttpResponse.json({ redirectUri: CLIENT_CALLBACK });
			}),
		);
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		fireEvent.click(
			await screen.findByRole(
				"checkbox",
				{ name: "Publish and use practice versions" },
				ROUTE_RENDER_WAIT,
			),
		);
		const assigned = captureNavigation();

		fireEvent.click(screen.getByRole("button", { name: "Allow" }));

		await waitFor(() => expect(assigned).toStrictEqual([CLIENT_CALLBACK]));
		expect(received).toStrictEqual([{ scopes: ["practices:read", "practices:write"] }]);
	});

	it("keeps a left out permission when the page loads again", async () => {
		serveRequest(false, { scopes: ["practices:read", "practices:write"] });
		const received: unknown[] = [];
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, async ({ request }) => {
				received.push(await request.json());
				return HttpResponse.json({ redirectUri: CLIENT_CALLBACK });
			}),
		);
		const { router } = renderRouteAtWithRouter(`/mcp/authorize?request=${REQUEST_ID}`);
		fireEvent.click(
			await screen.findByRole("checkbox", { name: "Change practices" }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() => expect(router.state.location.search).toHaveProperty("leftOut"));
		const address = router.state.location.href;
		cleanup();
		renderRouteAt(address);
		const change = await screen.findByRole(
			"checkbox",
			{ name: "Change practices" },
			ROUTE_RENDER_WAIT,
		);
		expect(change.getAttribute("aria-checked")).toBe("false");
		const assigned = captureNavigation();
		fireEvent.click(screen.getByRole("button", { name: "Allow" }));

		await waitFor(() => expect(assigned).toStrictEqual([CLIENT_CALLBACK]));
		expect(received).toStrictEqual([{ scopes: ["practices:read"] }]);
	});

	it("keeps a left out permission when the account signs in again", async () => {
		serveRequest(false, { scopes: ["practices:read", "practices:write"] });
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, () =>
				HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				),
			),
		);
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		fireEvent.click(
			await screen.findByRole("checkbox", { name: "Change practices" }, ROUTE_RENDER_WAIT),
		);
		const assigned = captureNavigation();
		fireEvent.click(screen.getByRole("button", { name: "Allow" }));
		fireEvent.click(
			await screen.findByRole("button", { name: "Continue with GitHub" }, ROUTE_RENDER_WAIT),
		);
		const signIn = new URL(String(assigned[0]), "http://localhost");
		cleanup();
		renderRouteAt(String(signIn.searchParams.get("returnTo")));

		const change = await screen.findByRole(
			"checkbox",
			{ name: "Change practices" },
			ROUTE_RENDER_WAIT,
		);
		expect(change.getAttribute("aria-checked")).toBe("false");
		expect(
			screen
				.getByRole("checkbox", { name: "Read practices and reviews" })
				.getAttribute("aria-checked"),
		).toBe("true");
	});

	it("asks a stale session to confirm access instead of reporting a failure", async () => {
		serveRequest();
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, () =>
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
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		const allow = await screen.findByRole("button", { name: "Allow" }, ROUTE_RENDER_WAIT);
		const assigned = captureNavigation();

		fireEvent.click(allow);

		const ask = await screen.findByRole("dialog", { name: "Confirm access" }, ROUTE_RENDER_WAIT);
		await within(ask).findByText(/within 5 minutes/u);
		expect(screen.queryByText("We could not complete this request")).toBeNull();
		expect(assigned).toStrictEqual([]);
	});
	it("never sends the browser to an address that is not HTTP or HTTPS", async () => {
		serveRequest();
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, () =>
				HttpResponse.json({ redirectUri: "javascript:alert(1)" }),
			),
		);
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		const allow = await screen.findByRole("button", { name: "Allow" }, ROUTE_RENDER_WAIT);
		const assigned = captureNavigation();

		fireEvent.click(allow);

		await screen.findByText("This client cannot connect", undefined, ROUTE_RENDER_WAIT);
		expect(assigned).toStrictEqual([]);
	});

	it("confirms with a passkey before it approves only what the account left chosen", async () => {
		serveRequest(true, { scopes: ["practices:read", "practices:write"] });
		const received: unknown[] = [];
		servePasskeyStepUp(received);
		const prompt = stubPasskeyPrompt();
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		const allow = await screen.findByRole(
			"button",
			{ name: "Allow with passkey" },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(screen.getByRole("checkbox", { name: "Change practices" }));
		const assigned = captureNavigation();

		fireEvent.click(allow);

		await waitFor(() => expect(assigned).toStrictEqual([CLIENT_CALLBACK]));
		expect(prompt).toHaveBeenCalledOnce();
		expect(received).toStrictEqual([
			"verification-options",
			"verification",
			"approval",
			{ scopes: ["practices:read"] },
		]);
	});

	it("approves nothing when the passkey prompt is closed", async () => {
		serveRequest(true);
		const received: string[] = [];
		servePasskeyStepUp(received);
		const prompt = stubPasskeyPrompt();
		prompt.mockRejectedValueOnce(new DOMException("closed", "NotAllowedError"));
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		const allow = await screen.findByRole(
			"button",
			{ name: "Allow with passkey" },
			ROUTE_RENDER_WAIT,
		);
		const assigned = captureNavigation();

		fireEvent.click(allow);

		await screen.findByText("Passkey verification failed", undefined, ROUTE_RENDER_WAIT);
		expect(received).toStrictEqual(["verification-options"]);
		expect(assigned).toStrictEqual([]);
	});

	it("keeps Allow focusable when a refusal arrives after a closed passkey prompt", async () => {
		serveRequest(true);
		servePasskeyStepUp([]);
		stubPasskeyPrompt().mockRejectedValueOnce(new DOMException("closed", "NotAllowedError"));
		const queryClient = testQueryClient();
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`, queryClient);
		const allow = await screen.findByRole(
			"button",
			{ name: "Allow with passkey" },
			ROUTE_RENDER_WAIT,
		);
		allow.focus();
		fireEvent.click(allow);
		await screen.findByText("Passkey verification failed", undefined, ROUTE_RENDER_WAIT);

		serveRequest(true, { refusal: "NOT_ADMIN" });
		await act(async () => queryClient.invalidateQueries());
		await screen.findByText("Workspace admin access required", undefined, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("button", { name: "Allow" })).toBe(allow);
		expect(allow.getAttribute("aria-disabled")).toBe("true");
		expect(allow.hasAttribute("disabled")).toBe(false);
		expect(document.activeElement).toBe(allow);
	});

	it("names the server's refusal when the approval fails after the passkey confirmed", async () => {
		serveRequest(true);
		const received: string[] = [];
		servePasskeyStepUp(received);
		stubPasskeyPrompt();
		server.use(
			http.put(`*/mcp/oauth/requests/${REQUEST_ID}/approval`, () =>
				HttpResponse.json(
					{
						status: 409,
						title: "Conflict",
						detail: "Confirm with your passkey, then approve the client.",
					},
					{ status: 409 },
				),
			),
		);
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);
		const allow = await screen.findByRole(
			"button",
			{ name: "Allow with passkey" },
			ROUTE_RENDER_WAIT,
		);
		const assigned = captureNavigation();

		fireEvent.click(allow);

		await screen.findByText(
			"Confirm with your passkey, then approve the client.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(assigned).toStrictEqual([]);
	});

	it("asks an account without a passkey to add one before it can allow", async () => {
		serveRequest(true);
		const received: string[] = [];
		servePasskeyStepUp(received, []);
		stubPasskeyPrompt();
		renderRouteAt(`/mcp/authorize?request=${REQUEST_ID}`);

		await screen.findByRole("button", { name: "Add a passkey" }, ROUTE_RENDER_WAIT);
		const allow = screen.getByRole("button", { name: "Allow with passkey" });
		expect(allow.hasAttribute("disabled")).toBe(true);
		expect(received).toStrictEqual([]);
	});
});
