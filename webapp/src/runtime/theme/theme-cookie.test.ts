import { describe, expect, it } from "vitest";

import { readThemeCookie, themeCookie } from "./theme-cookie";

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

describe("themeCookie", () => {
	it("writes a host-only cookie for one year over HTTPS", () => {
		expect(themeCookie("dark", true)).toBe(
			"hephaestus-theme=dark; Path=/; Max-Age=31536000; SameSite=Lax; Secure",
		);
	});

	it("omits Secure for local HTTP", () => {
		expect(themeCookie("light", false)).toBe(
			"hephaestus-theme=light; Path=/; Max-Age=31536000; SameSite=Lax",
		);
	});
});
