import { render } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import type * as themeCookieModule from "./theme-cookie";
import { ThemeProvider } from "./ThemeContext";

// jsdom serves every page from `localhost`, which no instance host contains. This page sits under
// the instance host, as the app does in production.
vi.mock("./theme-cookie", async (importOriginal) => ({
	...(await importOriginal<typeof themeCookieModule>()),
	legacyThemeCookieDomain: () => "hephaestus.build",
}));

function setThemeCookie(value: string) {
	// oxlint-disable-next-line unicorn/no-document-cookie -- jsdom has no Cookie Store; the provider under test reads document.cookie.
	document.cookie = `hephaestus-theme=${value}; Path=/`;
}

/** The cookie strings that the provider writes while it mounts. */
function cookieWritesWhileMounting(persistent: boolean): string[] {
	const writes: string[] = [];
	vi.spyOn(document, "cookie", "set").mockImplementation((cookie) => {
		writes.push(cookie);
	});
	render(<ThemeProvider defaultTheme="light" persistent={persistent} />);
	return writes;
}

describe("ThemeProvider and the shared cookie of an earlier release", () => {
	afterEach(() => {
		vi.restoreAllMocks();
		// oxlint-disable-next-line unicorn/no-document-cookie -- as above.
		document.cookie = "hephaestus-theme=; Path=/; Max-Age=0";
		document.documentElement.className = "";
	});

	it("writes the stored choice again as a host-only cookie, so a person who never changes the theme stops sending the shared one", () => {
		setThemeCookie("dark");

		expect(cookieWritesWhileMounting(true)).toStrictEqual([
			"hephaestus-theme=dark; Path=/; Max-Age=31536000; SameSite=Lax",
		]);
	});

	it("writes nothing when no theme is stored", () => {
		expect(cookieWritesWhileMounting(true)).toStrictEqual([]);
	});

	it("writes nothing when it is not persistent", () => {
		setThemeCookie("dark");

		expect(cookieWritesWhileMounting(false)).toStrictEqual([]);
	});
});
