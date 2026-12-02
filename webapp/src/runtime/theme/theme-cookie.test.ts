import { describe, expect, it } from "vitest";

import { legacyThemeCookieDomain, readThemeCookie, themeCookies } from "./theme-cookie";

const instance = { secure: true, instanceHost: "hephaestus.build" };

describe("readThemeCookie", () => {
	it("reads the theme among other cookies", () => {
		expect(readThemeCookie("a=1; hephaestus-theme=light; b=2")).toBe("light");
	});

	// A host under the instance host can write this cookie, so it may change only the theme.
	it("ignores a value that is not a theme", () => {
		expect(readThemeCookie("hephaestus-theme=solarized")).toBeUndefined();
		expect(readThemeCookie("hephaestus-theme=dark%3B%20x")).toBeUndefined();
		expect(readThemeCookie("")).toBeUndefined();
	});
});

describe("legacyThemeCookieDomain", () => {
	it.each(["hephaestus.build", "artemis.hephaestus.build"])(
		"names the shared domain that earlier releases set, on %s",
		(hostname) => {
			expect(legacyThemeCookieDomain({ ...instance, hostname })).toBe("hephaestus.build");
		},
	);

	it.each([
		["evilhephaestus.build", "hephaestus.build"],
		["docs.example.org", "hephaestus.build"],
		["localhost", "localhost"],
		["127.0.0.1", "127.0.0.1"],
	])("names none on %s under the instance host %s", (hostname, instanceHost) => {
		expect(legacyThemeCookieDomain({ ...instance, hostname, instanceHost })).toBeUndefined();
	});
});

describe("themeCookies", () => {
	it("ends the shared cookie of an earlier release, then writes a host-only, year-long, lax cookie", () => {
		expect(themeCookies("dark", { ...instance, hostname: "hephaestus.build" })).toStrictEqual([
			"hephaestus-theme=; Path=/; Max-Age=0; Domain=hephaestus.build; Secure",
			"hephaestus-theme=dark; Path=/; Max-Age=31536000; SameSite=Lax; Secure",
		]);
	});

	// A Domain attribute sends the cookie to every host under the instance host, the docs site included.
	it.each(["hephaestus.build", "artemis.hephaestus.build", "localhost"])(
		"never gives the cookie that holds the choice a Domain attribute, on %s",
		(hostname) => {
			const [choice] = themeCookies("light", { ...instance, hostname }).slice(-1);

			expect(choice).toMatch(/^hephaestus-theme=light; /u);
			expect(choice).not.toContain("Domain");
		},
	);

	it("writes one host-only cookie without Secure on a plain-HTTP local host", () => {
		expect(
			themeCookies("light", { hostname: "localhost", secure: false, instanceHost: "localhost" }),
		).toStrictEqual(["hephaestus-theme=light; Path=/; Max-Age=31536000; SameSite=Lax"]);
	});
});
