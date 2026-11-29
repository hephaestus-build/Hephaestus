import { describe, expect, it } from "vitest";

import { readThemeCookie, themeCookieDomain, themeCookies } from "./theme-cookie";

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

describe("themeCookieDomain", () => {
	it.each(["hephaestus.build", "artemis.hephaestus.build"])(
		"shares the cookie of %s across the instance host",
		(hostname) => {
			expect(themeCookieDomain({ ...instance, hostname })).toBe("hephaestus.build");
		},
	);

	it.each([
		["evilhephaestus.build", "hephaestus.build"],
		["localhost", "localhost"],
		["127.0.0.1", "127.0.0.1"],
	])("keeps the cookie of %s host-only under the instance host %s", (hostname, instanceHost) => {
		expect(themeCookieDomain({ ...instance, hostname, instanceHost })).toBeUndefined();
	});
});

describe("themeCookies", () => {
	it("expires a host-only twin, then writes a readable, year-long, lax cookie on the shared domain", () => {
		expect(themeCookies("dark", { ...instance, hostname: "hephaestus.build" })).toStrictEqual([
			"hephaestus-theme=; Path=/; Max-Age=0",
			"hephaestus-theme=dark; Path=/; Max-Age=31536000; SameSite=Lax; Domain=hephaestus.build; Secure",
		]);
	});

	it("writes one host-only cookie without Secure on a plain-HTTP local host", () => {
		expect(
			themeCookies("light", { hostname: "localhost", secure: false, instanceHost: "localhost" }),
		).toStrictEqual(["hephaestus-theme=light; Path=/; Max-Age=31536000; SameSite=Lax"]);
	});
});
