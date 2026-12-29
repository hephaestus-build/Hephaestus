/**
 * The theme preference is a cookie that the app writes host-only on the host that serves it (ADR 0200).
 * Each load writes the stored choice again. That write does not end a shared cookie from an earlier
 * release: hosts under its domain receive that one until it expires or is cleared.
 * `public/theme-init.js` reads the same name and values before paint.
 */
export const THEME_COOKIE = "hephaestus-theme";

export const THEMES = ["dark", "light", "system"] as const;

export type Theme = (typeof THEMES)[number];

const ONE_YEAR_SECONDS = 365 * 24 * 60 * 60;

/** A cookie from another source can carry any value, so only a known value is a theme. */
export function isTheme(value: string | null | undefined): value is Theme {
	return THEMES.some((theme) => theme === value);
}

export function readThemeCookie(cookies: string): Theme | undefined {
	// A new host-only choice can follow a shared cookie with the same name.
	for (const cookie of cookies.split(";").reverse()) {
		const [name, value] = cookie.trim().split("=");
		if (name === THEME_COOKIE && isTheme(value)) {
			return value;
		}
	}
	return undefined;
}

/** A theme choice stays on the host that serves the app. */
export function themeCookie(theme: Theme, secure: boolean): string {
	return [
		`${THEME_COOKIE}=${theme}`,
		"Path=/",
		`Max-Age=${ONE_YEAR_SECONDS}`,
		"SameSite=Lax",
		...(secure ? ["Secure"] : []),
	].join("; ");
}
