import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { currentUser } from "@/mocks/fixtures/auth";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { authClient } from "@/runtime/auth/auth-client";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode("/auth/error", "/login", "/verify-passkey", "/w/intro/onboarding", "/settings"),
	ROUTE_RENDER_WAIT.timeout,
);

const ONBOARDING = "/w/intro/onboarding?returnTo=%2Fw%2Fintro%2Factivity&step=accounts";

function stepUp(returnTo?: string): string {
	const search = new URLSearchParams({ code: "step_up_required" });
	if (returnTo !== undefined) {
		search.set("returnTo", returnTo);
	}
	return `/auth/error?${search}`;
}

beforeEach(() => {
	server.use(
		http.get("*/identity-providers", () =>
			HttpResponse.json([
				{
					serverId: 11,
					registrationId: "github",
					displayName: "GitHub",
					providerType: "GITHUB",
					use: "SIGN_IN",
					baseUrl: "https://github.com",
				},
				{
					serverId: 12,
					registrationId: "gitlab-lrz",
					displayName: "LRZ GitLab",
					providerType: "GITLAB",
					use: "SIGN_IN",
					baseUrl: "https://gitlab.lrz.de",
				},
				{
					serverId: 13,
					registrationId: "gitlab-com",
					displayName: "GitLab.com",
					providerType: "GITLAB",
					use: "SIGN_IN",
					baseUrl: "https://gitlab.com",
				},
				{
					registrationId: "figma",
					displayName: "Figma",
					providerType: "FIGMA",
					use: "SIGN_IN",
					baseUrl: "https://www.figma.com",
				},
				{
					registrationId: "slack",
					displayName: "Slack",
					providerType: "SLACK",
					use: "LINK_ONLY",
					baseUrl: "https://slack.com",
				},
			]),
		),
		// Only the LRZ GitLab origin is linked: any other sign-in, GitLab.com included, would resolve
		// a different account.
		http.get("*/user", () =>
			HttpResponse.json({
				...currentUser,
				linkedProviders: [{ serverId: 12, type: "GITLAB", serverUrl: "https://gitlab.lrz.de" }],
			}),
		),
	);
});

const realLocation = window.location;

afterEach(() => {
	Object.defineProperty(window, "location", { configurable: true, value: realLocation });
	vi.restoreAllMocks();
});

/** Replaces `window.location` with one that records every URL assigned to it, as `auth-client.test.ts` does. */
function captureNavigation(): string[] {
	const assigned: string[] = [];
	Object.defineProperty(window, "location", {
		configurable: true,
		value: { assign: (url: string) => assigned.push(url) },
	});
	return assigned;
}

it.each([
	["identity_processing_suppressed", "This account cannot be connected"],
	["provider_already_linked", "Another account is already connected"],
	["identity_uncertain", "We could not confirm that this account is yours"],
])("explains a refused link for %s", async (code, name) => {
	renderRouteAt(`/auth/error?code=${code}`);
	const heading = await screen.findByRole("heading", { name }, ROUTE_RENDER_WAIT);
	expect(heading.textContent).toBe(name);
});

describe("recent sign-in before linking", () => {
	it("signs a still signed-in developer in again with a linked provider, back to where linking was headed", async () => {
		renderRouteAt(stepUp(ONBOARDING));

		await userEvent.click(
			await screen.findByRole("button", { name: "Confirm access" }, ROUTE_RENDER_WAIT),
		);
		const lrz = await screen.findByRole("button", { name: "Continue with LRZ GitLab" });
		expect(screen.queryByRole("button", { name: "Continue with GitLab.com" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Continue with GitHub" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Continue with Figma" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Continue with Slack" })).toBeNull();
		const assigned = captureNavigation();
		await userEvent.click(lrz);

		expect(assigned).toHaveLength(1);
		const kickoff = new URL(String(assigned[0]));
		expect(kickoff.pathname).toBe("/api/auth/login");
		expect(kickoff.searchParams.get("provider")).toBe("gitlab-lrz");
		expect(kickoff.searchParams.get("returnTo")).toBe(ONBOARDING);
		expect(kickoff.searchParams.has("mode")).toBe(false);
	});

	it("returns a refusal that names no destination to settings", async () => {
		const login = vi.spyOn(authClient, "login").mockReturnValue(undefined);
		renderRouteAt(stepUp());

		await userEvent.click(
			await screen.findByRole("button", { name: "Confirm access" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(await screen.findByRole("button", { name: "Continue with LRZ GitLab" }));

		expect(login).toHaveBeenCalledExactlyOnceWith("gitlab-lrz", "/settings");
	});

	it("offers an ordinary sign-in carrying the destination once the session is gone", async () => {
		server.use(unauthenticatedUser);
		renderRouteAt(stepUp(ONBOARDING));

		const signIn = await screen.findByRole("link", { name: "Back to sign in" }, ROUTE_RENDER_WAIT);

		expect(
			new URL(String(signIn.getAttribute("href")), "http://app.test").searchParams.get("returnTo"),
		).toBe(ONBOARDING);
		expect(screen.queryByRole("button", { name: "Confirm access" })).toBeNull();
	});

	it("keeps other refusals on the plain sign-in link", async () => {
		renderRouteAt("/auth/error?code=link_requires_auth");

		const signIn = await screen.findByRole("link", { name: "Back to sign in" }, ROUTE_RENDER_WAIT);

		expect(signIn.getAttribute("href")).toBe("/login");
	});
});

describe("refusal codes", () => {
	it("gives a code named like a built-in property the generic message", async () => {
		renderRouteAt("/auth/error?code=toString");

		const heading = await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);

		expect(heading.textContent).toBe("We could not sign you in");
		expect(screen.getByRole("link", { name: "Back to sign in" }).getAttribute("href")).toBe(
			"/login",
		);
	});
});
