/* oxlint-disable no-restricted-properties -- Session scheduling needs wall-clock time, not render time. */
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef } from "react";

import { bindTabAccount, currentUserQueryOptions } from "./guard";
import { redirectToLogin, sessionRefused } from "./session-expiry";
import { refreshAccessToken } from "./session-refresh";

const REFRESH_SKEW_MS = 60_000;
const MAX_RENEWAL_DELAY_MS = 60 * 60_000;
const ACTIVITY_THROTTLE_MS = 10_000;
const ACTIVITY_EVENTS = ["pointerdown", "keydown", "scroll", "pointermove", "wheel"] as const;

export function useSessionKeepAlive() {
	const queryClient = useQueryClient();
	const { data: user } = useQuery(currentUserQueryOptions());
	const expiresAtSec = user?.accessTokenExpiresAt ?? undefined;
	const accountId = user?.id;

	const activeThisCycleRef = useRef(true);
	const previousExpiryRef = useRef<number | undefined>(undefined);

	useEffect(() => {
		if (accountId === undefined) {
			return;
		}
		bindTabAccount(queryClient, accountId);
		if (expiresAtSec === undefined) {
			return;
		}
		// Preserve activity through StrictMode effect replays.
		if (previousExpiryRef.current !== undefined && previousExpiryRef.current !== expiresAtSec) {
			activeThisCycleRef.current = false;
		}
		previousExpiryRef.current = expiresAtSec;
		let renewAtMs = Math.min(
			expiresAtSec * 1000 - REFRESH_SKEW_MS,
			Date.now() + MAX_RENEWAL_DELAY_MS,
		);
		let disposed = false;
		let timer: number;
		const schedule = () => {
			window.clearTimeout(timer);
			timer = window.setTimeout(
				() => {
					if (activeThisCycleRef.current && document.visibilityState === "visible") {
						void renew();
					}
				},
				Math.max(0, renewAtMs - Date.now()),
			);
		};
		const renew = async () => {
			const result = await refreshAccessToken();
			if (disposed || result === "unavailable") {
				return;
			}
			if (result === "refreshed") {
				// Rotation can succeed without extending exp at the absolute session ceiling.
				activeThisCycleRef.current = false;
				renewAtMs = Date.now() + MAX_RENEWAL_DELAY_MS;
				schedule();
			}
			// A pending read can belong to the cookie that preceded this renewal.
			const identityKey = currentUserQueryOptions().queryKey;
			await queryClient.cancelQueries({ queryKey: identityKey, exact: true });
			const refused = await sessionRefused(queryClient);
			// oxlint-disable-next-line typescript/no-unnecessary-condition -- TypeScript keeps `disposed` narrowed across the `await` (microsoft/TypeScript#9998); cleanup can set it while revalidation is pending.
			if (disposed) {
				return;
			}
			if (refused) {
				queryClient.clear();
				redirectToLogin();
				return;
			}
			if (result === "expired") {
				return;
			}
			const identity = queryClient.getQueryState(identityKey);
			if (identity?.status === "success" && identity.data?.accessTokenExpiresAt !== undefined) {
				renewAtMs = Math.min(renewAtMs, identity.data.accessTokenExpiresAt * 1000);
				schedule();
			}
		};

		let lastMark = 0;
		const markActive = () => {
			const now = Date.now();
			if (now - lastMark >= ACTIVITY_THROTTLE_MS) {
				lastMark = now;
				activeThisCycleRef.current = true;
				// The scheduled check may already have skipped this idle cycle.
				if (now >= renewAtMs) {
					void renew();
				}
			}
		};
		for (const ev of ACTIVITY_EVENTS) {
			window.addEventListener(ev, markActive, { passive: true });
		}

		schedule();

		const onWake = () => {
			if (document.visibilityState !== "visible") {
				return;
			}
			activeThisCycleRef.current = true;
			if (Date.now() >= renewAtMs) {
				void renew();
			}
		};
		document.addEventListener("visibilitychange", onWake);
		window.addEventListener("focus", onWake);

		return () => {
			disposed = true;
			window.clearTimeout(timer);
			for (const ev of ACTIVITY_EVENTS) {
				window.removeEventListener(ev, markActive);
			}
			document.removeEventListener("visibilitychange", onWake);
			window.removeEventListener("focus", onWake);
		};
	}, [accountId, expiresAtSec, queryClient]);
}

export function SessionKeepAlive() {
	useSessionKeepAlive();
	return null;
}
