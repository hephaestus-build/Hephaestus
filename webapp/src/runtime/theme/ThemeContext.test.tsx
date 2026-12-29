import { readFileSync } from "node:fs";
import path from "node:path";
import { runInThisContext } from "node:vm";

import { fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { readThemeCookie } from "./theme-cookie";
import { ThemeProvider, useTheme } from "./ThemeContext";

function clearThemeCookie() {
	// oxlint-disable-next-line unicorn/no-document-cookie -- jsdom has no Cookie Store; the provider under test reads document.cookie.
	document.cookie = "hephaestus-theme=; Path=/; Max-Age=0";
}

function setThemeCookie(value: string) {
	// oxlint-disable-next-line unicorn/no-document-cookie -- as above.
	document.cookie = `hephaestus-theme=${value}; Path=/`;
}

function ThemeButtons() {
	const { setTheme } = useTheme();
	return (
		<>
			<button type="button" onClick={() => setTheme("dark")}>
				Dark
			</button>
			<button type="button" onClick={() => setTheme("system")}>
				System
			</button>
		</>
	);
}

/** The theme class on the root, which `theme-tokens.css` and `styles.css` read. */
function paintedTheme(): string | undefined {
	const { classList } = document.documentElement;
	return ["dark", "light"].find((theme) => classList.contains(theme));
}

describe("ThemeProvider", () => {
	afterEach(() => {
		clearThemeCookie();
		document.documentElement.className = "";
	});

	it("keeps a theme change inside one example when two share the page", () => {
		document.documentElement.classList.add("light");
		render(
			<>
				<ThemeProvider scope="subtree" defaultTheme="light">
					<ThemeButtons />
				</ThemeProvider>
				<ThemeProvider scope="subtree" defaultTheme="light">
					<span>Second example</span>
				</ThemeProvider>
			</>,
		);
		const button = screen.getByRole("button", { name: "Dark" });
		fireEvent.click(button);
		expect(button.closest(".dark")).not.toBeNull();
		expect(screen.getByText("Second example").closest(".dark")).toBeNull();
		expect(paintedTheme()).toBe("light");
		expect(readThemeCookie(document.cookie)).toBeUndefined();
	});

	it("takes the theme from the cookie", () => {
		setThemeCookie("dark");

		render(<ThemeProvider defaultTheme="light" />);

		expect(paintedTheme()).toBe("dark");
	});

	it("writes a new choice to the cookie", () => {
		render(
			<ThemeProvider defaultTheme="light">
				<ThemeButtons />
			</ThemeProvider>,
		);

		fireEvent.click(screen.getByRole("button", { name: "Dark" }));

		expect(readThemeCookie(document.cookie)).toBe("dark");
		expect(paintedTheme()).toBe("dark");
	});

	// A host that no instance host contains can hold no shared cookie, so the stored choice stays as it is.
	it("does not write a stored choice again where no shared cookie can exist", () => {
		setThemeCookie("dark");
		const writes: string[] = [];
		vi.spyOn(document, "cookie", "set").mockImplementation((cookie) => {
			writes.push(cookie);
		});

		render(<ThemeProvider defaultTheme="light" />);

		expect(writes).toStrictEqual([]);
		vi.restoreAllMocks();
	});

	it("neither reads nor writes the cookie when it is not persistent", () => {
		setThemeCookie("dark");

		render(
			<ThemeProvider defaultTheme="light" persistent={false}>
				<ThemeButtons />
			</ThemeProvider>,
		);

		expect(paintedTheme()).toBe("light");
		fireEvent.click(screen.getByRole("button", { name: "System" }));
		expect(readThemeCookie(document.cookie)).toBe("dark");
	});
});

describe("theme-init.js", () => {
	const script = readFileSync(
		path.join(import.meta.dirname, "../../../public/theme-init.js"),
		"utf8",
	);

	afterEach(() => {
		clearThemeCookie();
		document.documentElement.className = "";
	});

	it("applies the cookie's theme before the app mounts", () => {
		setThemeCookie("dark");

		runInThisContext(script);

		expect(paintedTheme()).toBe("dark");
	});

	it("follows the system when the cookie holds no known theme", () => {
		setThemeCookie("solarized");
		const dark = Object.assign(window.matchMedia("(prefers-color-scheme: dark)"), {
			matches: true,
		});
		const matchMedia = vi.spyOn(window, "matchMedia").mockReturnValue(dark);

		runInThisContext(script);
		matchMedia.mockRestore();

		expect(paintedTheme()).toBe("dark");
		expect(document.documentElement.classList.contains("solarized")).toBe(false);
	});

	// The script cannot import the TypeScript reader, so the two must agree on every cookie string.
	// The test environment's `matchMedia` reports light, so a missing theme paints light.
	it.each([
		["hephaestus-theme=dark", "dark", "dark"],
		["a=1; hephaestus-theme=light; b=2", "light", "light"],
		["hephaestus-theme=solarized; hephaestus-theme=dark", "dark", "dark"],
		["hephaestus-theme=", undefined, "light"],
		["other-hephaestus-theme=dark", undefined, "light"],
	])("reads %j as readThemeCookie does", (cookies, choice, painted) => {
		const cookieGetter = vi.spyOn(document, "cookie", "get").mockReturnValue(cookies);

		runInThisContext(script);
		cookieGetter.mockRestore();

		expect(readThemeCookie(cookies)).toBe(choice);
		expect(paintedTheme()).toBe(painted);
	});
});
