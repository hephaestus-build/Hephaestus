/**
 * The theme preference is one cookie for the instance host and the hosts under it, so it follows a
 * person to the public workspace hosts and the docs site (ADR 0155). `public/theme-init.js` and the
 * docs site read the same name and values before paint.
 */
export const THEME_COOKIE = "hephaestus-theme";

export const THEMES = ["dark", "light", "system"] as const;

export type Theme = (typeof THEMES)[number];

const ONE_YEAR_SECONDS = 365 * 24 * 60 * 60;

/** Any host under the instance host can set this cookie, so only a known value is a theme. */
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
 * The instance host when this page is on it or under it; otherwise the cookie stays host-only. It
 * carries the theme alone: the auth cookies stay host-only.
 */
export function themeCookieDomain({ hostname, instanceHost }: CookieScope): string | undefined {
	if (!DOMAIN_NAME.test(instanceHost)) {
		return undefined;
	}
	return hostname === instanceHost || hostname.endsWith(`.${instanceHost}`)
		? instanceHost
		: undefined;
}

/**
 * The cookies to write for a choice. A host-only twin from an earlier release would be listed first
 * and win every read, so writing the shared cookie expires it.
 */
export function themeCookies(theme: Theme, scope: CookieScope): string[] {
	const domain = themeCookieDomain(scope);
	const shared = [
		`${THEME_COOKIE}=${theme}`,
		"Path=/",
		`Max-Age=${ONE_YEAR_SECONDS}`,
		"SameSite=Lax",
		...(domain === undefined ? [] : [`Domain=${domain}`]),
		...(scope.secure ? ["Secure"] : []),
	].join("; ");
	return domain === undefined ? [shared] : [`${THEME_COOKIE}=; Path=/; Max-Age=0`, shared];
}
