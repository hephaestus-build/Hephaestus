import { createRouter } from "@tanstack/react-router";
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import * as passkeySupport from "@/areas/accounts/lib/passkey-support";
import * as passkeys from "@/areas/accounts/signin/passkeys";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { currentUser } from "@/mocks/fixtures/auth";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { routeTree } from "@/routeTree.gen";
import {
	ACCOUNT_DELETED_NOTICE_LIFETIME_MS,
	recordAccountDeleted,
} from "@/runtime/auth/account-deleted-notice";
import { authClient } from "@/runtime/auth/auth-client";
import { deferred, pending } from "@/test/async";
import { captureNavigation, restoreNavigation } from "@/test/navigation";
import { expectPendingRetry, holdReadRetry } from "@/test/read-retry";
import { ROUTE_RENDER_WAIT, loadRouteCode, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/", "/about", "/login"), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	server.use(
		unauthenticatedUser,
		http.get("*/identity-providers", () =>
			HttpResponse.json([
				{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB", use: "SIGN_IN" },
			]),
		),
	);
});

afterEach(() => {
	vi.restoreAllMocks();
});

describe("passkey sign-in", () => {
	const challengeId = "ab265a5b-b502-4a23-b20b-c77e304a58c5";
	const optionsJson = JSON.stringify({
		challenge: "Y2hhbGxlbmdl",
		rpId: "localhost",
		allowCredentials: [],
		userVerification: "required",
	});
	const button = { name: "Sign in with a passkey" };

	beforeEach(() => {
		vi.spyOn(passkeySupport, "passkeysSupported").mockReturnValue(true);
		server.use(
			http.post("*/auth/passkey/options", () => HttpResponse.json({ challengeId, optionsJson })),
		);
	});

	it("starts a passkey prompt on the landing page and preserves the destination", async () => {
		const prompt = vi.spyOn(passkeys, "assertPasskey").mockResolvedValue("landing assertion");
		let returnTo: string | null = null;
		server.use(
			http.post("*/auth/passkey", ({ request }) => {
				returnTo = new URL(request.url).searchParams.get("returnTo");
				return HttpResponse.json({ returnTo });
			}),
		);
		const destination = "/?sendFeedback=true#example";
		const { router } = renderRouteAtWithRouter(destination);
		const direct = await screen.findByRole("button", button, ROUTE_RENDER_WAIT);
		const assigned = captureNavigation();
		try {
			await userEvent.click(direct);
			await waitFor(() => expect(assigned).toStrictEqual([destination]));
			expect(returnTo).toBe(destination);
			expect(prompt).toHaveBeenCalledOnce();
			expect(router.state.location.pathname).toBe("/");
			expect(screen.queryByRole("dialog")).toBeNull();
		} finally {
			restoreNavigation();
		}
	});

	it("keeps the landing page and offers providers when the device has no passkey or the prompt closes", async () => {
		vi.spyOn(passkeys, "assertPasskey").mockRejectedValue(
			new DOMException("Canceled", "NotAllowedError"),
		);
		const { router } = renderRouteAtWithRouter("/");
		await userEvent.click(await screen.findByRole("button", button, ROUTE_RENDER_WAIT));
		const dialog = within(await screen.findByRole("dialog"));
		await dialog.findByRole("button", { name: "Continue with GitHub" });
		expect(router.state.location.pathname).toBe("/");
		expect(dialog.queryByText("Couldn’t sign in with a passkey")).toBeNull();
	});

	it("omits direct sign-in on an instance that offers no sign-in provider", async () => {
		server.use(http.get("*/identity-providers", () => HttpResponse.json([])));
		renderRouteAtWithRouter("/");
		await screen.findByRole("banner", undefined, ROUTE_RENDER_WAIT);
		const header = within(screen.getByRole("banner"));
		await userEvent.click(header.getByRole("button", { name: "Sign in" }));
		await screen.findByText("No sign-in providers available");
		await userEvent.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(header.queryByRole("button", button)).toBeNull();
	});

	it("sends the page behind the dialog and follows the return path the server accepts", async () => {
		const prompt = vi.spyOn(passkeys, "assertPasskey").mockResolvedValue("signed assertion");
		let sent: unknown;
		let destination: string | null = null;
		server.use(
			http.post("*/auth/passkey", async ({ request }) => {
				sent = await request.json();
				destination = new URL(request.url).searchParams.get("returnTo");
				return HttpResponse.json({ returnTo: "/about" });
			}),
		);
		renderRouteAtWithRouter("/about#team");
		await userEvent.click(
			await screen.findByRole("button", { name: "Sign in" }, ROUTE_RENDER_WAIT),
		);
		const action = await screen.findByRole("button", button);
		const assigned = captureNavigation();
		try {
			await userEvent.click(action);
			await waitFor(() => expect(assigned).toStrictEqual(["/about"]));
			expect(prompt.mock.calls[0]?.[0]).toBe(optionsJson);
			expect(sent).toStrictEqual({ challengeId, credentialJson: "signed assertion" });
			expect(destination).toBe("/about#team");
		} finally {
			restoreNavigation();
		}
	});

	it("clears a refusal on retry and stays quiet when the person cancels", async () => {
		const prompt = vi
			.spyOn(passkeys, "assertPasskey")
			.mockResolvedValueOnce("signed assertion")
			.mockRejectedValueOnce(new DOMException("Canceled", "NotAllowedError"));
		server.use(
			http.post("*/auth/passkey", () => HttpResponse.json({ status: 401 }, { status: 401 })),
		);
		renderRouteAtWithRouter("/login");
		await userEvent.click(await screen.findByRole("button", button, ROUTE_RENDER_WAIT));
		await screen.findByText("Couldn’t sign in with a passkey");
		await userEvent.click(screen.getByRole("button", button));
		await waitFor(() => expect(prompt).toHaveBeenCalledTimes(2));
		await screen.findByRole("button", button);
		expect(within(screen.getByRole("main")).getByRole("alert").textContent).toBe("");
	});

	it("offers another try if the challenge never arrives", async () => {
		server.use(http.post("*/auth/passkey/options", () => HttpResponse.error()));
		renderRouteAtWithRouter("/login");
		await userEvent.click(await screen.findByRole("button", button, ROUTE_RENDER_WAIT));
		await screen.findByText("Couldn’t reach Hephaestus");
		expect(screen.getByRole<HTMLButtonElement>("button", button).disabled).toBe(false);
	});
	it("starts again with a fresh challenge when the verification reply is lost", async () => {
		const secondId = "77076514-ffdd-4088-980d-d31a6a2cb2ac";
		const prompt = vi
			.spyOn(passkeys, "assertPasskey")
			.mockResolvedValueOnce("first")
			.mockResolvedValueOnce("second");
		const sent: unknown[] = [];
		server.use(
			http.post("*/auth/passkey", async ({ request }) => {
				sent.push(await request.json());
				return HttpResponse.error();
			}),
		);
		renderRouteAtWithRouter("/login");
		await userEvent.click(await screen.findByRole("button", button, ROUTE_RENDER_WAIT));
		await screen.findByText("Couldn’t reach Hephaestus");
		server.use(
			http.post("*/auth/passkey/options", () =>
				HttpResponse.json({ challengeId: secondId, optionsJson }),
			),
			http.post("*/auth/passkey", async ({ request }) => {
				sent.push(await request.json());
				return HttpResponse.json({ returnTo: "/" });
			}),
		);
		const assigned = captureNavigation();
		try {
			await userEvent.click(screen.getByRole("button", button));
			await waitFor(() => expect(assigned).toStrictEqual(["/"]));
			expect(prompt).toHaveBeenCalledTimes(2);
			expect(sent).toStrictEqual([
				{ challengeId, credentialJson: "first" },
				{ challengeId: secondId, credentialJson: "second" },
			]);
		} finally {
			restoreNavigation();
		}
	});

	it("cancels the request for a challenge when the dialog closes before the prompt", async () => {
		const loading = deferred<AbortSignal>();
		const release = deferred();
		const prompt = vi.spyOn(passkeys, "assertPasskey");
		server.use(
			http.post("*/auth/passkey/options", async ({ request }) => {
				loading.resolve(request.signal);
				await release.promise;
				return HttpResponse.json({ challengeId, optionsJson });
			}),
		);
		renderRouteAtWithRouter("/about?login=true");
		await userEvent.click(await screen.findByRole("button", button, ROUTE_RENDER_WAIT));
		const signal = await loading.promise;
		try {
			await userEvent.keyboard("{Escape}");
			await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
			expect(signal.aborted).toBe(true);
		} finally {
			release.resolve();
		}
		expect(prompt).not.toHaveBeenCalled();
	});

	it("aborts an open passkey prompt when the dialog closes", async () => {
		const prompt = vi.spyOn(passkeys, "assertPasskey").mockReturnValue(pending<string>());
		renderRouteAtWithRouter("/about?login=true");
		await userEvent.click(await screen.findByRole("button", button, ROUTE_RENDER_WAIT));
		await waitFor(() => expect(prompt).toHaveBeenCalledOnce());
		await userEvent.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(prompt.mock.calls[0]?.[1]?.aborted).toBe(true);
	});

	it("clears the last refusal when the dialog closes", async () => {
		vi.spyOn(passkeys, "assertPasskey").mockResolvedValue("signed assertion");
		server.use(
			http.post("*/auth/passkey", () => HttpResponse.json({ status: 401 }, { status: 401 })),
		);
		renderRouteAtWithRouter("/about?login=true");
		await userEvent.click(await screen.findByRole("button", button, ROUTE_RENDER_WAIT));
		await screen.findByText("Couldn’t sign in with a passkey");
		await userEvent.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		await userEvent.click(await screen.findByRole("button", { name: "Sign in" }));
		await screen.findByRole("button", button);
		expect(screen.queryByText("Couldn’t sign in with a passkey")).toBeNull();
	});
});

describe("contextual sign-in", () => {
	it.each([
		["/about", "GitHub"],
		["/pair?request=4b8f0c1e-0000-4000-8000-000000000002", "Figma"],
	])("orders sign-in options for %s and keeps the return address", async (destination, first) => {
		server.use(
			http.get("*/identity-providers", () =>
				HttpResponse.json([
					{
						registrationId: "github",
						displayName: "GitHub",
						providerType: "GITHUB",
						use: "SIGN_IN",
					},
					{ registrationId: "figma", displayName: "Figma", providerType: "FIGMA", use: "SIGN_IN" },
					{ registrationId: "docs", providerType: "DOCS", use: "LINK_ONLY" },
					{ registrationId: "unknown", providerType: "GITLAB", use: "UNKNOWN" },
					{ registrationId: "legacy", providerType: "OIDC" },
				]),
			),
		);
		const login = vi.spyOn(authClient, "login").mockReturnValue(undefined);
		renderRouteAtWithRouter(`/login?returnTo=${encodeURIComponent(destination)}`);
		const buttons = await screen.findAllByRole(
			"button",
			{ name: /^Continue with /u },
			ROUTE_RENDER_WAIT,
		);
		expect(buttons).toHaveLength(2);
		expect(buttons.at(0)?.textContent).toBe(`Continue with ${first}`);
		await userEvent.click(screen.getByRole("button", { name: "Continue with Figma" }));
		expect(login).toHaveBeenCalledWith("figma", destination);
	});

	it("keeps the page mounted with a shareable login URL, and supports back/forward and dismissal", async () => {
		const { router, queryClient } = renderRouteAtWithRouter("/about#team");
		const signIn = await screen.findByRole("button", { name: "Sign in" }, ROUTE_RENDER_WAIT);
		const content = screen.getByRole("heading", { name: "About Hephaestus" });
		await userEvent.click(signIn);
		await screen.findByRole("dialog");
		await screen.findByRole("button", { name: "Continue with GitHub" });
		expect(router.state.location.pathname).toBe("/about");
		expect(router.state.location.maskedLocation?.pathname).toBe("/login");
		expect(router.state.location.maskedLocation?.search).toMatchObject({ returnTo: "/about#team" });
		expect(screen.getByRole("heading", { name: "About Hephaestus", hidden: true })).toBe(content);
		// A new router models reloading the same history entry: temporary masking must not survive.
		const reloadedRouter = createRouter({
			...ROUTER_SEARCH,
			routeTree,
			history: router.history,
			context: { queryClient, auth: undefined },
		});
		expect(reloadedRouter.state.location.pathname).toBe("/login");
		expect(reloadedRouter.state.location.search).toMatchObject({ returnTo: "/about#team" });
		act(() => router.history.back());
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(router.state.location.href).toBe("/about#team");
		act(() => router.history.forward());
		await screen.findByRole("dialog");
		await userEvent.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(router.state.location.href).toBe("/about#team");
		await waitFor(() => expect(document.activeElement).toBe(signIn));
	});

	it("opens the same sign-in dialog from the landing page", async () => {
		renderRouteAtWithRouter("/");
		await screen.findAllByRole("button", { name: "Sign in" }, ROUTE_RENDER_WAIT);
		await userEvent.click(
			within(
				screen.getByRole("region", { name: "Start with the work in front of you." }),
			).getByRole("button", {
				name: "Sign in",
			}),
		);
		const dialog = await screen.findByRole("dialog");
		within(dialog).getByRole("button", { name: "Continue with GitHub" });
	});

	it("moves focus to the first provider when the providers arrive after the window opened", async () => {
		const providers = deferred();
		server.use(
			http.get("*/identity-providers", async () => {
				await providers.promise;
				return HttpResponse.json([
					{
						registrationId: "github",
						displayName: "GitHub",
						providerType: "GITHUB",
						use: "SIGN_IN",
					},
				]);
			}),
		);
		renderRouteAtWithRouter("/about?login=true");
		const dialog = await screen.findByRole("dialog", {}, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(document.activeElement?.textContent).toBe("Loading sign-in options…"),
		);

		providers.resolve();

		const first = await within(dialog).findByRole("button", { name: "Continue with GitHub" });
		await waitFor(() => expect(document.activeElement).toBe(first));
	});

	it("renders a standalone login for a shared URL without a background page", async () => {
		renderRouteAtWithRouter("/login?returnTo=%2Fabout");
		await screen.findByRole("button", { name: "Continue with GitHub" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("dialog")).toBeNull();
	});

	it("preserves the public destination when sign-in is opened by an unmasked URL", async () => {
		const login = vi.spyOn(authClient, "login").mockReturnValue(undefined);
		const { router } = renderRouteAtWithRouter("/about?login=true&source=invite#team");
		await userEvent.click(
			await screen.findByRole("button", { name: "Continue with GitHub" }, ROUTE_RENDER_WAIT),
		);
		expect(login).toHaveBeenCalledWith("github", "/about?source=invite#team");
		await userEvent.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(router.state.location.href).toBe("/about?source=invite#team");
	});

	it("shows the account deletion notice once, and not again after a reload", async () => {
		recordAccountDeleted(String(currentUser.id));
		renderRouteAtWithRouter("/login");
		const notice = await screen.findByRole("note", undefined, ROUTE_RENDER_WAIT);
		expect(notice.textContent).toContain("Your account is deleted");
		expect(notice.textContent).toContain("Nobody can sign in to this account again");
		// A fresh render models the reload.
		cleanup();
		renderRouteAtWithRouter("/login");
		await screen.findByRole("button", { name: "Continue with GitHub" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("note")).toBeNull();
	});

	it.each([
		["account-erasure-pending", "Your deletion request was accepted"],
		["account-erasure-needs-admin", "Your deletion request needs an instance admin"],
	] as const)("shows the %s notice after sign-out", async (state, title) => {
		recordAccountDeleted(String(currentUser.id), state);
		renderRouteAtWithRouter("/login");
		const notice = await screen.findByRole("note", undefined, ROUTE_RENDER_WAIT);
		expect(notice.textContent).toContain(title);
		expect(notice.textContent).not.toContain("Your account is deleted");
	});

	it("does not show an account deletion notice recorded too long ago", async () => {
		// oxlint-disable-next-line no-restricted-properties -- The record expires in wall-clock time.
		const recordedAt = Date.now() - ACCOUNT_DELETED_NOTICE_LIFETIME_MS;
		vi.spyOn(Date, "now").mockReturnValueOnce(recordedAt);
		recordAccountDeleted(String(currentUser.id));
		renderRouteAtWithRouter("/login");
		await screen.findByRole("button", { name: "Continue with GitHub" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("note")).toBeNull();
	});

	it("uses the generic error for inherited object-property names", async () => {
		renderRouteAtWithRouter("/login?error=__proto__");
		await screen.findByText("We could not sign you in", undefined, ROUTE_RENDER_WAIT);
		expect(within(screen.getByRole("main")).getByRole("alert").textContent).toContain(
			"Try again. If it keeps failing, contact your instance operator.",
		);
	});

	it("signs in as the dev admin and returns to the requested page", async () => {
		server.use(
			http.get("*/identity-providers", () =>
				HttpResponse.json([
					{ registrationId: "dev", displayName: "Dev", providerType: "DEV", use: "DEV_SIGN_IN" },
				]),
			),
		);
		let sent: unknown;
		server.use(
			http.post("*/auth/dev-login", async ({ request }) => {
				sent = await request.json();
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAtWithRouter("/login?returnTo=%2Fabout");
		const button = await screen.findByRole(
			"button",
			{ name: "Continue as dev admin" },
			ROUTE_RENDER_WAIT,
		);
		const assigned = captureNavigation();
		try {
			await userEvent.click(button);
			await waitFor(() => expect(assigned).toStrictEqual(["/about"]));
			expect(sent).toStrictEqual({ username: "dev-admin", admin: true });
		} finally {
			restoreNavigation();
		}
	});

	it("shows why dev sign-in failed and lets the reader retry", async () => {
		server.use(
			http.get("*/identity-providers", () =>
				HttpResponse.json([
					{ registrationId: "dev", displayName: "Dev", providerType: "DEV", use: "DEV_SIGN_IN" },
				]),
			),
			http.post("*/auth/dev-login", () => new HttpResponse(null, { status: 403 })),
		);
		renderRouteAtWithRouter("/login");
		await userEvent.click(
			await screen.findByRole("button", { name: "Continue as dev admin" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("Dev sign-in failed (403)");
		expect(
			screen.getByRole<HTMLButtonElement>("button", { name: "Continue as dev admin" }).disabled,
		).toBe(false);
	});

	it("keeps Retry focused while sign-in options load again", async () => {
		const { readCount, finish } = holdReadRetry("*/identity-providers", () =>
			HttpResponse.json([
				{ registrationId: "gitlab", displayName: "GitLab", providerType: "GITLAB", use: "SIGN_IN" },
			]),
		);
		renderRouteAtWithRouter("/login");
		const main = within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT));
		await main.findByRole("alert", undefined, ROUTE_RENDER_WAIT);
		const retry = await main.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		try {
			await expectPendingRetry(retry, readCount);
		} finally {
			finish();
		}
		await screen.findByRole("button", { name: "Continue with GitLab" });
	});
});
