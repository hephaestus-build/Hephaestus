// oxlint-disable eslint/max-classes-per-file -- Session callers handle pairing expiry and deferred checks separately.
import { createClient } from "./api/client/index.ts";
import {
	createHostPairing,
	getHostTeam,
	listHostTeams,
	logoutHostSession,
	redeemHostPairing,
	refreshHostSession,
} from "./api/sdk.gen.ts";
import type { HostSessionRefresh, HostTeam } from "./api/types.gen.ts";
import {
	createCodePair,
	isPairingId,
	pairingShouldWait,
	POLL_INTERVAL_MS,
	retryDelay,
} from "./pairing.ts";
import {
	hasSessionTokens,
	isRecord,
	isText,
	type SavedSession,
	type SessionStore,
} from "./session-storage.ts";

export type SessionState =
	| {
			kind:
				| "disconnected"
				| "connecting"
				| "checking"
				| "connected"
				| "reconnect"
				| "notice"
				| "signing-out";
	  }
	| { kind: "approval"; pairingId: string; userCode: string };

interface SessionOptions {
	origin: string;
	fetch: typeof fetch;
	store: SessionStore;
	crypto: Pick<Crypto, "getRandomValues"> | undefined;
	now: () => number;
	wait: (delay: number, signal: AbortSignal) => Promise<void>;
	onState: (state: SessionState) => void;
}

export class PairingExpiredError extends Error {
	override name = "PairingExpiredError";
}

export class RefreshDeferredError extends Error {
	readonly retryAt?: number;

	constructor(retryAt?: number) {
		super("Hephaestus could not check this connection yet.");
		this.name = "RefreshDeferredError";
		this.retryAt = retryAt;
	}
}

export const REFRESH_TIMEOUT_MS = 15_000;

interface Reply<T> {
	response?: Response;
	data?: T;
	error?: unknown;
}

interface RequestRules {
	expiresAt?: number;
	poll?: boolean;
	owner?: { pairingId: string };
}

type PanelSession = SavedSession & { accessToken?: string };

function isTeam(value: unknown): value is HostTeam {
	return (
		isRecord(value) &&
		isText(value.teamId) &&
		isText(value.teamName) &&
		isText(value.workspaceSlug) &&
		isText(value.workspaceName)
	);
}

function checked<T>(reply: Reply<unknown>, valid: (value: unknown) => value is T): T {
	if (reply.response?.ok !== true || !valid(reply.data)) {
		throw new Error("Hephaestus did not return the expected response.");
	}
	return reply.data;
}

async function refreshDeadline<T>(send: (signal: AbortSignal) => Promise<T>, signal: AbortSignal) {
	signal.throwIfAborted();
	const deadline = new AbortController();
	const requestSignal = AbortSignal.any([signal, deadline.signal]);
	// oxlint-disable-next-line promise/avoid-new -- Bound the wait even if fetch does not settle on abort.
	const canceled = new Promise<never>((_resolve, reject) => {
		requestSignal.addEventListener("abort", () => reject(new Error("Refresh stopped.")), {
			once: true,
		});
	});
	const timer = setTimeout(() => deadline.abort(), REFRESH_TIMEOUT_MS);
	try {
		return await Promise.race([send(requestSignal), canceled]);
	} finally {
		clearTimeout(timer);
	}
}

export function createHostSession({
	origin,
	fetch,
	store,
	crypto,
	now,
	wait,
	onState,
}: SessionOptions) {
	const client = createClient({
		baseUrl: `${origin}/api`,
		fetch,
		credentials: "omit",
		redirect: "error",
	});
	let phase: SessionState = { kind: "disconnected" };
	const noticeState: SessionState = { kind: "notice" };
	let rateLimitedUntil = 0;
	let refreshRetryAt: number | undefined;
	let lifetime = new AbortController();
	let tokens: PanelSession | undefined;
	let inFlightRefresh: Promise<void> | undefined;
	const accountChanged = new Error("The stored connection changed.");

	function show(state: SessionState) {
		if (state !== phase) {
			phase = state;
			onState(state);
		}
	}

	function hasConnection() {
		return phase.kind === "connected" || phase.kind === "notice" || phase.kind === "checking";
	}

	async function request<T>(
		send: () => Promise<Reply<T>>,
		signal: AbortSignal,
		{ expiresAt = Infinity, poll = false, owner }: RequestRules = {},
	) {
		let retry = false;
		for (;;) {
			signal.throwIfAborted();
			const time = now();
			const start = Math.max(time, rateLimitedUntil);
			if (start >= expiresAt) {
				throw new PairingExpiredError();
			}
			if (start > time) {
				await wait(Math.min(start - time, 2_147_483_647), signal);
				continue;
			}
			if (owner) {
				await requireCurrent(owner.pairingId, signal);
				if (rateLimitedUntil > now()) {
					continue;
				}
			}
			const reply = await send();
			signal.throwIfAborted();
			const { response } = reply;
			if (response?.status === 429) {
				const delay = retryDelay(response.headers.get("Retry-After"), now());
				rateLimitedUntil = Math.max(
					rateLimitedUntil,
					now() + Math.max(poll ? POLL_INTERVAL_MS : 0, delay),
				);
				if (!retry || poll) {
					retry = true;
					continue;
				}
			}
			return reply;
		}
	}

	async function restore() {
		tokens = await store.read();
		show({ kind: tokens ? "checking" : "disconnected" });
	}

	async function connect() {
		if (phase.kind !== "disconnected" && phase.kind !== "reconnect") {
			return;
		}
		const previous = phase;
		const { signal } = lifetime;
		show({ kind: "connecting" });
		try {
			const { verifier, challenge } = createCodePair(crypto);
			const pairing = checked(
				await request(
					async () =>
						createHostPairing({
							client,
							signal,
							body: {
								codeChallenge: challenge,
								codeChallengeMethod: "S256",
								clientKind: "FIGMA_PLUGIN",
								deviceLabel: "Figma",
							},
						}),
					signal,
				),
				(value): value is { expiresAt: string; pairingId: string; userCode: string } =>
					isRecord(value) &&
					isPairingId(value.pairingId) &&
					typeof value.userCode === "string" &&
					/^[A-Z0-9]{8}$/u.test(value.userCode) &&
					typeof value.expiresAt === "string" &&
					Number.isFinite(Date.parse(value.expiresAt)),
			);
			const { pairingId, userCode } = pairing;
			const expiresAt = Date.parse(pairing.expiresAt);
			show({ kind: "approval", pairingId, userCode });
			while (now() + POLL_INTERVAL_MS < expiresAt) {
				await wait(POLL_INTERVAL_MS, signal);
				const reply = await request(
					async () =>
						redeemHostPairing({
							client,
							signal,
							path: { pairingId },
							body: { codeVerifier: verifier },
						}),
					signal,
					{ expiresAt, poll: true },
				);
				const status = reply.response?.status;
				if (status === 404) {
					break;
				}
				if (pairingShouldWait(status, reply.error)) {
					continue;
				}
				const granted = checked(reply, hasSessionTokens);
				const saved = {
					pairingId,
					revision: 0,
					refreshToken: granted.refreshToken,
				};
				// The panel can no longer cancel once the server has redeemed the pairing.
				show({ kind: "connecting" });
				if (!(await store.write(saved))) {
					throw new Error("Another panel already has a connection.");
				}
				refreshRetryAt = undefined;
				tokens = { ...saved, accessToken: granted.accessToken };
				show({ kind: "connected" });
				return;
			}
			throw new PairingExpiredError();
		} catch (error) {
			if (!signal.aborted) {
				show(previous);
				throw error;
			}
		}
	}

	function cancelPairing() {
		if (phase.kind === "approval") {
			lifetime.abort();
			lifetime = new AbortController();
			show({ kind: "disconnected" });
		}
	}

	async function requireCurrent(pairingId: string, signal: AbortSignal) {
		const current = await store.owns(pairingId);
		signal.throwIfAborted();
		if (!current) {
			if (tokens?.pairingId === pairingId) {
				tokens = undefined;
				show({ kind: "reconnect" });
			}
			throw accountChanged;
		}
	}

	async function discard(old: SavedSession, signal: AbortSignal) {
		tokens = undefined;
		try {
			await store.clear(old.pairingId, old.revision);
		} finally {
			if (!signal.aborted) {
				show({ kind: "reconnect" });
			}
		}
	}

	async function refreshOwner(previous: SavedSession, signal: AbortSignal) {
		if (previous.spent !== true && (await store.owns(previous.pairingId, previous.revision))) {
			signal.throwIfAborted();
			return previous;
		}
		const newer = await store.read({ pairingId: previous.pairingId, revision: previous.revision });
		signal.throwIfAborted();
		if (newer) {
			tokens = newer;
		} else {
			await discard(previous, signal);
		}
		return newer;
	}

	async function sendRefresh(old: SavedSession, signal: AbortSignal) {
		const reply = await refreshDeadline(
			async (requestSignal) =>
				refreshHostSession({
					client,
					signal: requestSignal,
					body: { refreshToken: old.refreshToken },
				}),
			signal,
		);
		signal.throwIfAborted();
		if (reply.response?.status === 429) {
			const header = reply.response.headers.get("Retry-After");
			const time = now();
			refreshRetryAt = header === null ? undefined : time + retryDelay(header, time);
			throw new RefreshDeferredError(refreshRetryAt);
		}
		return checked(
			reply,
			(value): value is HostSessionRefresh =>
				isRecord(value) &&
				isText(value.accessToken) &&
				typeof value.accessTokenExpiresAt === "string" &&
				Number.isFinite(Date.parse(value.accessTokenExpiresAt)) &&
				typeof value.sessionExpiresAt === "string" &&
				Number.isFinite(Date.parse(value.sessionExpiresAt)) &&
				(value.refreshToken === undefined ||
					(isText(value.refreshToken) && value.refreshToken !== old.refreshToken)),
		);
	}

	async function renew(previous: SavedSession, signal: AbortSignal) {
		if (refreshRetryAt !== undefined && now() < refreshRetryAt) {
			throw new RefreshDeferredError(refreshRetryAt);
		}
		const old = await refreshOwner(previous, signal);
		if (!old) {
			return;
		}
		let refreshed;
		try {
			refreshed = await sendRefresh(old, signal);
		} catch (error) {
			if (signal.aborted) {
				throw error;
			}
			if (error instanceof RefreshDeferredError) {
				tokens = { ...old, accessToken: undefined };
				throw error;
			}
			// An unusable reply may follow a rotation. Never send that secret again.
			await discard(old, signal);
			return;
		}
		refreshRetryAt = undefined;
		if (refreshed.refreshToken === undefined) {
			tokens = { ...old, spent: true, accessToken: refreshed.accessToken };
			await store.clear(old.pairingId, old.revision);
			return;
		}
		const saved = {
			pairingId: old.pairingId,
			revision: old.revision + 1,
			refreshToken: refreshed.refreshToken,
		};
		try {
			if (await store.write(saved, old.revision)) {
				tokens = { ...saved, accessToken: refreshed.accessToken };
				return;
			}
		} catch (error) {
			await discard(old, signal);
			throw error;
		}
		await discard(old, signal);
	}

	async function refresh(used: SavedSession, signal: AbortSignal) {
		inFlightRefresh ??= (async () => {
			// Publish the flight before any work can settle it.
			await Promise.resolve();
			try {
				await renew(used, signal);
			} finally {
				inFlightRefresh = undefined;
			}
		})();
		return inFlightRefresh;
	}

	async function withAccess<T>(
		send: (auth: string, signal: AbortSignal) => Promise<Reply<T>>,
	): Promise<Reply<T> | undefined> {
		const used = tokens;
		if (!used || !hasConnection()) {
			return undefined;
		}
		const { signal } = lifetime;
		const { pairingId } = used;
		const retryingNotice = phase === noticeState;
		async function call(session: PanelSession | undefined) {
			if (session?.pairingId !== pairingId || session.accessToken === undefined) {
				return;
			}
			const { accessToken } = session;
			const reply = await request(async () => send(accessToken, signal), signal, {
				owner: { pairingId },
			});
			if (reply.response?.status === 428) {
				show(noticeState);
				return;
			}
			if (reply.response?.ok === true && retryingNotice && phase === noticeState) {
				show({ kind: "connected" });
			}
			return reply;
		}

		try {
			const needsAccessToken = used.accessToken === undefined;
			if (needsAccessToken) {
				await refresh(used, signal);
				signal.throwIfAborted();
				if (tokens?.accessToken !== undefined && phase.kind === "checking") {
					show({ kind: "connected" });
				}
			}
			const current = tokens;
			const reply = await call(current);
			if (current && reply?.response?.status === 401 && !needsAccessToken) {
				if (!retryingNotice && phase === noticeState) {
					return undefined;
				}
				if (tokens === current) {
					await refresh(current, signal);
				} else if (inFlightRefresh) {
					await inFlightRefresh;
				}
				return await call(tokens);
			}
			return reply;
		} catch (error) {
			if (error !== accountChanged) {
				throw error;
			}
			return undefined;
		}
	}

	async function listTeams() {
		const reply = await withAccess(async (auth, signal) => listHostTeams({ client, auth, signal }));
		return (
			reply &&
			checked(reply, (value): value is HostTeam[] => Array.isArray(value) && value.every(isTeam))
		);
	}

	async function getTeam({ teamId, workspaceSlug }: Pick<HostTeam, "teamId" | "workspaceSlug">) {
		const reply = await withAccess(async (auth, signal) =>
			getHostTeam({ client, auth, signal, path: { workspaceSlug, teamId } }),
		);
		return reply && checked(reply, isTeam);
	}

	async function logout() {
		const saved = tokens;
		if (!saved || !hasConnection()) {
			return;
		}
		const previous = phase;
		show({ kind: "signing-out" });
		lifetime.abort();
		lifetime = new AbortController();
		const { signal } = lifetime;
		try {
			// Wait for any storage write already started by a refresh. Logout accepts any secret in the family.
			try {
				await inFlightRefresh;
			} catch {
				// The saved secret can still end the session.
			}
			const reply = await request(
				async () =>
					logoutHostSession({ client, signal, body: { refreshToken: saved.refreshToken } }),
				signal,
				{ owner: { pairingId: saved.pairingId } },
			);
			if (reply.response?.status !== 204) {
				throw new Error("Hephaestus did not sign out this editor.");
			}
			tokens = undefined;
			await store.clear(saved.pairingId);
			show({ kind: "disconnected" });
		} catch (error) {
			show(tokens ? previous : { kind: "reconnect" });
			if (error !== accountChanged) {
				throw error;
			}
		}
	}

	return { restore, connect, cancelPairing, listTeams, getTeam, logout };
}
