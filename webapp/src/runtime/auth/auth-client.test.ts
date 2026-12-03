import { HttpResponse, http } from "msw";
import { afterEach, assert, describe, expect, it } from "vitest";

import type { CurrentUserView } from "@/api/types.gen";
import { hasText } from "@/lib/text";
import { currentUser } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";

import { applyStateChangingHeaders, authClient, toUserProfile } from "./auth-client";
import { takeReturnFragment } from "./return-fragment";

function makeCurrentUser(overrides: Partial<CurrentUserView> = {}): CurrentUserView {
	return {
		consent: currentUser.consent,
		id: 7,
		displayName: "Ada Lovelace",
		appRole: "USER",
		status: "ACTIVE",
		roles: ["user"],
		...overrides,
	};
}
describe("toUserProfile", () => {
	it("maps the core CurrentUserView fields onto UserProfile", () => {
		const profile = toUserProfile(
			makeCurrentUser({
				id: 42,
				displayName: "Ada Lovelace",
				username: "ada",
				primaryEmail: "ada@example.com",
				roles: ["user", "admin"],
				identityProvider: "GITHUB",
				gitProviderId: "1001",
			}),
		);

		expect(profile.id).toBe("42");
		expect(profile.username).toBe("ada");
		expect(profile.email).toBe("ada@example.com");
		expect(profile.name).toBe("Ada Lovelace");
		expect(profile.firstName).toBe("Ada");
		expect(profile.lastName).toBe("Lovelace");
		expect(profile.roles).toStrictEqual(["user", "admin"]);
		expect(profile.identityProvider).toBe("GITHUB");
	});

	it("maps gitProviderId to githubId only for GITHUB", () => {
		const profile = toUserProfile(
			makeCurrentUser({ identityProvider: "GITHUB", gitProviderId: "1001" }),
		);
		expect(profile.githubId).toBe("1001");
		expect(profile.gitlabId).toBeUndefined();
	});

	it("maps gitProviderId to gitlabId only for GITLAB", () => {
		const profile = toUserProfile(
			makeCurrentUser({ identityProvider: "GITLAB", gitProviderId: "2002" }),
		);
		expect(profile.gitlabId).toBe("2002");
		expect(profile.githubId).toBeUndefined();
	});

	it("falls back to username for the name when displayName is missing, and defaults missing fields", () => {
		const profile = toUserProfile(
			makeCurrentUser({
				displayName: undefined,
				username: "solo",
				primaryEmail: undefined,
				roles: undefined,
				identityProvider: undefined,
				gitProviderId: undefined,
			}),
		);
		expect(profile.name).toBe("solo");
		expect(profile.firstName).toBe("solo");
		expect(profile.lastName).toBe("");
		expect(profile.email).toBe("");
		expect(profile.roles).toStrictEqual([]);
		expect(profile.identityProvider).toBeUndefined();
		expect(profile.githubId).toBeUndefined();
		expect(profile.gitlabId).toBeUndefined();
	});

	it("treats a single-word display name as the first name with empty last name", () => {
		const profile = toUserProfile(makeCurrentUser({ displayName: "Cher" }));
		expect(profile.firstName).toBe("Cher");
		expect(profile.lastName).toBe("");
	});
});

const realLocation = window.location;

function restoreLocation() {
	Object.defineProperty(window, "location", { configurable: true, value: realLocation });
}

/** Replaces `window.location` with one that records every URL assigned to it. */
function captureNavigation(): string[] {
	const assigned: string[] = [];
	Object.defineProperty(window, "location", {
		configurable: true,
		value: {
			origin: "http://localhost:4200",
			assign: (url: string) => {
				assigned.push(url);
			},
		},
	});
	return assigned;
}

function setCookie(raw: string) {
	Object.defineProperty(document, "cookie", { configurable: true, get: () => raw });
}

function req(method: string): Request {
	return new Request("http://localhost:3000/api/user", { method });
}

describe("authClient.login — returnTo forwarding (safeReturnTo guard)", () => {
	afterEach(restoreLocation);

	it("redirects to the server kickoff carrying a safe same-origin returnTo", () => {
		const assigned = captureNavigation();
		authClient.login("gitlab", "/settings/account");
		expect(assigned).toHaveLength(1);
		const [target] = assigned;
		assert(hasText(target));
		const url = new URL(target);
		expect(`${url.origin}${url.pathname}`).toBe("http://localhost:3000/api/auth/login");
		expect(url.searchParams.get("provider")).toBe("gitlab");
		expect(url.searchParams.get("returnTo")).toBe("/settings/account");
	});

	it("drops an unsafe (open-redirect) returnTo down to '/'", () => {
		const assigned = captureNavigation();
		authClient.login("github", "//evil.example.com/phish");
		const [target] = assigned;
		assert(hasText(target));
		const url = new URL(target);
		expect(url.searchParams.get("returnTo")).toBe("/");
	});

	it("defaults the provider to github when no idpHint is given", () => {
		const assigned = captureNavigation();
		authClient.login(undefined, "/dashboard");
		const [target] = assigned;
		assert(hasText(target));
		const url = new URL(target);
		expect(url.searchParams.get("provider")).toBe("github");
		expect(url.searchParams.get("returnTo")).toBe("/dashboard");
	});

	it("keeps the fragment in the tab, so a secret in it never reaches the server", () => {
		const assigned = captureNavigation();
		authClient.login("staging", "/join/acme#secret-token");
		const [target] = assigned;
		assert(hasText(target));
		expect(target).not.toContain("secret-token");
		expect(new URL(target).searchParams.get("returnTo")).toBe("/join/acme");
		expect(takeReturnFragment("/elsewhere")).toBeUndefined();
	});

	it("keeps the fragment in the tab when an account links another sign-in", () => {
		const assigned = captureNavigation();
		authClient.linkAccount("staging", "/join/acme#secret-token");
		const [target] = assigned;
		assert(hasText(target));
		expect(target).not.toContain("secret-token");
		expect(new URL(target).searchParams.get("returnTo")).toBe("/join/acme");
		expect(takeReturnFragment("/join/acme")).toBe("secret-token");
	});

	it("gives the held fragment back once, for the path it was held for", () => {
		captureNavigation();
		authClient.login("staging", "/join/acme#secret-token");
		expect(takeReturnFragment("/join/acme")).toBe("secret-token");
		expect(takeReturnFragment("/join/acme")).toBeUndefined();
	});
});

describe("applyStateChangingHeaders (app-wide CSRF)", () => {
	afterEach(() => {
		setCookie("");
	});

	it("adds the CSRF double-submit header on state-changing methods", () => {
		setCookie("__Host-XSRF-TOKEN=tok-123");
		const r = applyStateChangingHeaders(req("POST"));
		expect(r.headers.get("X-XSRF-TOKEN")).toBe("tok-123");
	});

	it("sends NO CSRF header on safe methods", () => {
		setCookie("__Host-XSRF-TOKEN=tok-123");
		expect(applyStateChangingHeaders(req("GET")).headers.get("X-XSRF-TOKEN")).toBeNull();
		expect(applyStateChangingHeaders(req("HEAD")).headers.get("X-XSRF-TOKEN")).toBeNull();
	});

	it("omits the CSRF header (fail-safe) when the token cookie is absent", () => {
		setCookie("");
		expect(applyStateChangingHeaders(req("POST")).headers.get("X-XSRF-TOKEN")).toBeNull();
	});
});

describe("authClient.logout", () => {
	afterEach(restoreLocation);

	it.each([204, 401])(
		"returns home when HTTP %i confirms the session has ended",
		async (status) => {
			server.use(http.post("*/auth/logout", () => new HttpResponse(null, { status })));
			const assigned = captureNavigation();
			await authClient.logout();
			expect(assigned).toStrictEqual(["/"]);
		},
	);

	it.each([403, 503])("does not disguise HTTP %i as a successful sign-out", async (status) => {
		server.use(http.post("*/auth/logout", () => new HttpResponse(null, { status })));
		const assigned = captureNavigation();
		await expect(authClient.logout()).rejects.toThrow("Could not sign out.");
		expect(assigned).toStrictEqual([]);
	});

	it("keeps sign-out retryable when the connection fails", async () => {
		server.use(http.post("*/auth/logout", () => HttpResponse.error(), { once: true }));
		const assigned = captureNavigation();
		await expect(authClient.logout()).rejects.toThrow("Could not sign out.");
		expect(assigned).toStrictEqual([]);
		server.use(http.post("*/auth/logout", () => new HttpResponse(null, { status: 204 })));
		await authClient.logout();
		expect(assigned).toStrictEqual(["/"]);
	});
});

describe("authClient.devLogin", () => {
	afterEach(restoreLocation);

	it("returns to a safe path of this origin", async () => {
		server.use(http.post("*/auth/dev-login", () => new HttpResponse(null, { status: 204 })));
		const assigned = captureNavigation();
		await authClient.devLogin("ada", false, "/x/..//evil.com");
		expect(assigned).toStrictEqual(["/"]);
	});
});
