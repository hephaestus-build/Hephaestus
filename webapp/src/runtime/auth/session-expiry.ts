import type { QueryClient } from "@tanstack/react-query";

import { apiBasePath } from "@/runtime/api-base-path";
import { clearTabSession, currentUserQueryOptions, serverUnreachable } from "@/runtime/auth/guard";
import { safeReturnTo } from "@/runtime/auth/return-to";
import {
	refreshAccessToken,
	sessionRefreshedRecently,
	SESSION_COOLDOWN_MS,
} from "@/runtime/auth/session-refresh";

const WORKSPACE_SIGN_IN = /^\/w\/[^/]+\/login$/u;

// Identity probes can return 401 anonymously; auth requests must not trigger recursive recovery.
function isExemptFromSessionExpiry(pathname: string, url: string): boolean {
	let requestPath = url;
	try {
		requestPath = new URL(url, window.location.origin).pathname;
	} catch {
		// Match the original path if URL parsing fails.
	}
	const base = apiBasePath();
	if (base && requestPath.startsWith(`${base}/`)) {
		requestPath = requestPath.slice(base.length);
	}
	if (requestPath === "/user") {
		return true;
	}
	// Browser reports go out as a tab hides; a refusal must not sign the reader out of a background tab.
	if (requestPath === "/web-vitals" || requestPath === "/browser-faults") {
		return true;
	}
	if (requestPath.startsWith("/auth/")) {
		return true;
	}
	// A sign-in page, the app's or a workspace's, is where a reader with no session belongs. Its
	// anonymous requests may be refused, and a refusal there must not send the reader to /login.
	if (pathname === "/login" || WORKSPACE_SIGN_IN.test(pathname) || pathname.startsWith("/auth/")) {
		return true;
	}
	return false;
}

export async function handlePossibleSessionExpiry(
	response: Response,
	queryClient: QueryClient,
): Promise<boolean> {
	if (response.status !== 401) {
		return false;
	}

	const { pathname } = window.location;
	if (isExemptFromSessionExpiry(pathname, response.url)) {
		return false;
	}
	await recoverOrLogout(queryClient, window.location.pathname + window.location.search);
	return true;
}

let recovery: Promise<void> | null = null;
let identityCheckedAt = 0;

async function recoverOrLogout(queryClient: QueryClient, currentPath: string): Promise<void> {
	recovery ??= doRecoverOrLogout(queryClient, currentPath).finally(() => {
		recovery = null;
	});
	return recovery;
}

/** Reads the identity now: a 401 from a request that left before the last renewal is late. */
async function readSession(
	queryClient: QueryClient,
): Promise<"signed-in" | "refused" | "unavailable"> {
	try {
		await queryClient.query({ ...currentUserQueryOptions(), staleTime: 0 });
		return "signed-in";
	} catch (error) {
		return serverUnreachable(error) ? "unavailable" : "refused";
	}
}

/**
 * A refused renewal can be late: another tab, or another workspace address that shares the cookie
 * but not the lock, renewed first, and its successor is already in use. Only a refused identity
 * ends the session.
 */
export async function sessionRefused(queryClient: QueryClient): Promise<boolean> {
	return (await readSession(queryClient)) === "refused";
}

// Every renewal rotates the cookie, so recovery renews only when the current cookie is refused.
async function doRecoverOrLogout(queryClient: QueryClient, currentPath: string): Promise<void> {
	// Identity probes are throttled within this tab; they never suppress a keep-alive renewal.
	// oxlint-disable-next-line no-restricted-properties -- Recovery throttling uses wall-clock time.
	if (sessionRefreshedRecently() || Date.now() - identityCheckedAt < SESSION_COOLDOWN_MS) {
		return;
	}
	const session = await readSession(queryClient);
	if (session === "unavailable") {
		return;
	}
	if (session === "refused") {
		const result = await refreshAccessToken();
		if (result === "unavailable") {
			return;
		}
		if (result === "expired") {
			const confirmed = await readSession(queryClient);
			if (confirmed === "unavailable") {
				return;
			}
			if (confirmed === "refused") {
				redirectToLogin(queryClient, currentPath);
				return;
			}
		}
	} else {
		// oxlint-disable-next-line no-restricted-properties -- Recovery throttling uses wall-clock time.
		identityCheckedAt = Date.now();
	}
	// Refetch queries, but never replay mutations after an ambiguous failure.
	void queryClient.invalidateQueries();
}

export function redirectToLogin(
	queryClient: QueryClient,
	currentPath = window.location.pathname + window.location.search,
): void {
	const target = new URL("/login", window.location.origin);
	target.searchParams.set("returnTo", safeReturnTo(currentPath));
	clearTabSession(queryClient);
	window.location.assign(target.toString());
}

export function __resetSessionRecoveryForTests(): void {
	recovery = null;
	identityCheckedAt = 0;
}
