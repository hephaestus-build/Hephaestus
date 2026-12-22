import { describe, expect, it } from "vitest";

import { callbackErrorMessage, readCallback, signInUrl } from "~/background/sign-in";

const REDIRECT = "https://ijkajblcbajjpjbknfgdiiiljipafiko.chromiumapp.org/callback";
const CODE = "A".repeat(43);

describe("readCallback", () => {
	it("accepts the exact redirect with the exact state", () => {
		expect(
			readCallback(`${REDIRECT}?code=${CODE}&state=s1`, { redirectUri: REDIRECT, state: "s1" }),
		).toStrictEqual({ code: CODE });
	});

	it.each([
		[`${REDIRECT}?code=${CODE}&state=other`, "state"],
		[`${REDIRECT}?code=${CODE}`, "state"],
		[`${REDIRECT}?code=${CODE}&state=s1&state=s1`, "state"],
		[`${REDIRECT}/x?code=${CODE}&state=s1`, "invalid"],
		[`https://evil.chromiumapp.org/callback?code=${CODE}&state=s1`, "invalid"],
		[`${REDIRECT}?code=short&state=s1`, "invalid"],
		[`${REDIRECT}?code=${CODE}&code=${CODE}&state=s1`, "invalid"],
		[`${REDIRECT}?error=access_denied&state=s1`, "access_denied"],
	])("refuses %s", (url, error) => {
		expect(readCallback(url, { redirectUri: REDIRECT, state: "s1" })).toStrictEqual({ error });
	});
});

describe("callbackErrorMessage", () => {
	it("points a person without a linked account to User settings", () => {
		expect(callbackErrorMessage("no_account")).toContain("User settings");
	});

	it("says that Figma did not finish, for a sign-in and for a connection", () => {
		expect(callbackErrorMessage("connection_failed")).toBe(
			"We could not finish with Figma. Try again. If it keeps failing, contact your instance operator.",
		);
	});

	it("tells a blocked person why the sign-in stopped", () => {
		expect(callbackErrorMessage("account_blocked")).toBe(
			"An instance admin blocked this account, so it cannot sign in. Ask your instance admin to unblock it.",
		);
	});

	it("sends a person whose identity is uncertain to the privacy contact", () => {
		expect(callbackErrorMessage("identity_uncertain")).toBe(
			"We could not confirm that this account is yours. Write to the privacy contact that your instance’s privacy notice names.",
		);
	});

	it("keeps an unknown code generic", () => {
		expect(callbackErrorMessage("oauth_failure")).toBe(
			"We could not finish signing you in. Try again.",
		);
	});
});

describe("signInUrl", () => {
	const instance = {
		origin: "https://hephaestus.example.test",
		apiBase: "https://hephaestus.example.test/api",
		webAppOrigin: "https://hephaestus.example.test",
	};
	const params = { clientId: "id", redirectUri: REDIRECT, challenge: "c", state: "s" };

	it("starts a provider sign-in on the API in client mode", () => {
		const url = new URL(
			signInUrl(instance, { kind: "provider", registrationId: "gitlab-lrz" }, params),
		);
		expect(url.origin + url.pathname).toBe("https://hephaestus.example.test/api/auth/login");
		expect(Object.fromEntries(url.searchParams)).toStrictEqual({
			provider: "gitlab-lrz",
			mode: "client",
			client_id: "id",
			redirect_uri: REDIRECT,
			code_challenge: "c",
			code_challenge_method: "S256",
			state: "s",
		});
	});

	it("starts a development sign-in at its own endpoint", () => {
		const url = new URL(signInUrl(instance, { kind: "dev", username: "e2e", admin: true }, params));
		expect(url.pathname).toBe("/api/auth/dev-login/client");
		expect(url.searchParams.get("username")).toBe("e2e");
		expect(url.searchParams.get("admin")).toBe("true");
	});
});
