/**
 * The theme preference is one cookie on the host that serves the app. It is host-only: no other host
 * under the instance host, the docs site included, receives it (ADR 0155, amendment of 2026-12-02).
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
	for (const cookie of cookies.split(";")) {
		const [name, value] = cookie.trim().split("=");
		if (name === THEME_COOKIE && isTheme(value)) {
			return value;
		}
	}
	return undefined;
}

interface CookieScope {
	hostname: string;
	secure: boolean;
	instanceHost: string;
}

/** A name that ends in a letter label: a browser refuses `Domain=` for an IP address or `localhost`. */
const DOMAIN_NAME = /\.[a-z][a-z0-9-]*$/u;

/**
 * The domain of the cookie that earlier releases shared with every host under the instance host: the
 * instance host, when this page is on it or under it. A browser of this host may still hold that cookie.
 */
export function legacyThemeCookieDomain({
	hostname,
	instanceHost,
}: CookieScope): string | undefined {
	if (!DOMAIN_NAME.test(instanceHost)) {
		return undefined;
	}
	return hostname === instanceHost || hostname.endsWith(`.${instanceHost}`)
		? instanceHost
		: undefined;
}

/**
 * The cookies to write for a choice: first the end of the shared cookie of an earlier release, which
 * every host under the instance host would still receive and which, listed first, would win every
 * read; then the host-only cookie.
 */
export function themeCookies(theme: Theme, scope: CookieScope): string[] {
	const legacyDomain = legacyThemeCookieDomain(scope);
	const secure = scope.secure ? ["Secure"] : [];
	const hostOnly = [
		`${THEME_COOKIE}=${theme}`,
		"Path=/",
		`Max-Age=${ONE_YEAR_SECONDS}`,
		"SameSite=Lax",
		...secure,
	].join("; ");
	if (legacyDomain === undefined) {
		return [hostOnly];
	}
	const endShared = [
		`${THEME_COOKIE}=`,
		"Path=/",
		"Max-Age=0",
		`Domain=${legacyDomain}`,
		...secure,
	];
	return [endShared.join("; "), hostOnly];
}
