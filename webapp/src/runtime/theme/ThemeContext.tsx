import { createContext, useContext, useEffect, useState } from "react";

import environment from "@/environment";

import { legacyThemeCookieDomain, readThemeCookie, type Theme, themeCookies } from "./theme-cookie";

function cookieScope() {
	return {
		hostname: window.location.hostname,
		secure: window.location.protocol === "https:",
		instanceHost: new URL(environment.clientUrl).hostname,
	};
}

function writeThemeCookie(theme: Theme) {
	for (const cookie of themeCookies(theme, cookieScope())) {
		// oxlint-disable-next-line unicorn/no-document-cookie -- `theme-init.js` must read it synchronously before paint; the async Cookie Store cannot serve that read.
		document.cookie = cookie;
	}
}

interface ThemeProviderProps {
	children?: React.ReactNode;
	defaultTheme?: Theme;
	/** Off where the theme is chosen around the app, as in Storybook: no cookie is read or written. */
	persistent?: boolean;
}

interface ThemeProviderState {
	theme: Theme;
	setTheme: (theme: Theme) => void;
}

/**
 * A working default rather than a sentinel `useTheme` would throw on: a theme-aware component has to
 * render on its own in a test or a story, with no shell around it.
 */
const NO_PROVIDER: ThemeProviderState = {
	theme: "system",
	setTheme: () => {
		/* nothing above to update; the theme stays "system" */
	},
};

const ThemeProviderContext = createContext<ThemeProviderState>(NO_PROVIDER);

export function ThemeProvider({
	children,
	defaultTheme = "system",
	persistent = true,
	...props
}: ThemeProviderProps) {
	const [theme, setTheme] = useState<Theme>(() => {
		if (!persistent) {
			return defaultTheme;
		}
		return readThemeCookie(document.cookie) ?? defaultTheme;
	});

	// Earlier releases shared the cookie with every host under the instance host. Writing the stored
	// choice again ends that cookie, so a person who never changes the theme stops sending it too.
	useEffect(() => {
		if (!persistent || legacyThemeCookieDomain(cookieScope()) === undefined) {
			return;
		}
		const stored = readThemeCookie(document.cookie);
		if (stored !== undefined) {
			writeThemeCookie(stored);
		}
	}, [persistent]);

	useEffect(() => {
		const root = window.document.documentElement;

		root.classList.remove("light", "dark");

		let appliedTheme: "light" | "dark";
		if (theme === "system") {
			appliedTheme = window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light";
		} else {
			appliedTheme = theme;
		}

		root.classList.add(appliedTheme);

		const metaThemeColor = document.querySelector('meta[name="theme-color"]');
		if (metaThemeColor) {
			const color = appliedTheme === "dark" ? "hsl(0 0% 10%)" : "hsl(0 0% 100%)";
			metaThemeColor.setAttribute("content", color);
		}
	}, [theme]);

	const contextValue: ThemeProviderState = {
		theme,
		setTheme: (next: Theme) => {
			if (persistent) {
				writeThemeCookie(next);
			}
			setTheme(next);
		},
	};

	return (
		<ThemeProviderContext {...props} value={contextValue}>
			{children}
		</ThemeProviderContext>
	);
}

export const useTheme = () => useContext(ThemeProviderContext);
