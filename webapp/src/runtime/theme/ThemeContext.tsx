import { createContext, useContext, useEffect, useState } from "react";

import { useMediaQuery } from "@/hooks/use-media-query";

import { readThemeCookie, type Theme, themeCookie } from "./theme-cookie";

interface ThemeProviderProps {
	children?: React.ReactNode;
	defaultTheme?: Theme;
	/** Off where the theme is chosen around the app, as in Storybook: no cookie is read or written. */
	persistent?: boolean;
	/** Apply the theme to a single example when several share a document. */
	scope?: "document" | "subtree";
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
	scope = "document",
	persistent: persist = true,
	...props
}: ThemeProviderProps) {
	const persistent = scope === "document" && persist;
	const [theme, setTheme] = useState<Theme>(() => {
		if (!persistent) {
			return defaultTheme;
		}
		return readThemeCookie(document.cookie) ?? defaultTheme;
	});

	const systemDark = useMediaQuery("(prefers-color-scheme: dark)");
	const systemTheme = systemDark ? "dark" : "light";
	const appliedTheme = theme === "system" ? systemTheme : theme;

	useEffect(() => {
		if (scope === "subtree") {
			return;
		}
		const root = window.document.documentElement;

		root.classList.remove("light", "dark");

		root.classList.add(appliedTheme);

		const metaThemeColor = document.querySelector('meta[name="theme-color"]');
		if (metaThemeColor) {
			const color = appliedTheme === "dark" ? "#0c0b0a" : "#ffffff";
			metaThemeColor.setAttribute("content", color);
		}
	}, [scope, appliedTheme]);

	const contextValue: ThemeProviderState = {
		theme,
		setTheme: (next: Theme) => {
			if (persistent) {
				// oxlint-disable-next-line unicorn/no-document-cookie -- theme-init.js reads the choice synchronously before paint.
				document.cookie = themeCookie(next, window.location.protocol === "https:");
			}
			setTheme(next);
		},
	};

	return (
		<ThemeProviderContext {...props} value={contextValue}>
			{scope === "subtree" ? (
				<div
					className={`${appliedTheme} bg-background text-foreground`}
					data-theme-scope={appliedTheme}
				>
					{children}
				</div>
			) : (
				children
			)}
		</ThemeProviderContext>
	);
}

export const useTheme = () => useContext(ThemeProviderContext);
