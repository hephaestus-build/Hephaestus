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
			kind: "disconnected" | "connecting" | "checking" | "connected" | "notice" | "signing-out";
	  }
	| { kind: "reconnect"; pairingChanged?: true }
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

export const SESSION_REQUEST_TIMEOUT_MS = 15_000;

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

const revisionOf = (session: SavedSession) => `${session.pairingId}:${session.revision}`;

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

async function sessionDeadline<T>(send: (signal: AbortSignal) => Promise<T>, signal: AbortSignal) {
	signal.throwIfAborted();
	const deadline = new AbortController();
	const requestSignal = AbortSignal.any([signal, deadline.signal]);
	// oxlint-disable-next-line promise/avoid-new -- Bound the wait even if fetch does not settle on abort.
	const canceled = new Promise<never>((_resolve, reject) => {
		requestSignal.addEventListener("abort", () => reject(new Error("Session request stopped.")), {
			once: true,
		});
	});
	const timer = setTimeout(() => deadline.abort(), SESSION_REQUEST_TIMEOUT_MS);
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
	let lifetime = new AbortController();
	let tokens: PanelSession | undefined;
	let inFlightRefresh: Promise<void> | undefined;
	const spent = new Set<string>();
	const pendingClears = new Set<{ pairingId: string; revision?: number }>();
	const accountChanged = new Error("The stored connection changed.");
	const canRefresh = (session: SavedSession) =>
		session.spent !== true && !spent.has(revisionOf(session));

	async function flushClears() {
		for (const entry of pendingClears) {
			await store.clear(entry.pairingId, entry.revision);
			pendingClears.delete(entry);
		}
	}

	async function storage<T>(operation: () => Promise<T>) {
		await flushClears();
		return operation();
	}

	async function clear(pairingId: string, revision?: number) {
		pendingClears.add({ pairingId, revision });
		await flushClears();
	}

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
		tokens = await storage(async () => store.read());
		show({ kind: tokens ? "checking" : "disconnected" });
	}

	async function endSession(saved: SavedSession, signal: AbortSignal) {
		return sessionDeadline(
			async (requestSignal) =>
				logoutHostSession({
					client,
					signal: requestSignal,
					body: { refreshToken: saved.refreshToken },
				}),
			signal,
		);
	}

	async function storeAndRead(saved: SavedSession, expectedRevision?: number) {
		try {
			const written = await storage(async () => store.write(saved, expectedRevision));
			if (written && expectedRevision !== undefined) {
				return saved;
			}
		} catch {
			// A lost acknowledgment can still mean the record was stored.
		}
		let current;
		try {
			current = await storage(async () => store.read());
		} catch {
			// Without a read-back, ownership is unknown.
		}
		return current;
	}

	async function loseOwnership(
		held: SavedSession,
		current: SavedSession | undefined,
		signal: AbortSignal,
		pairingChanged?: true,
	) {
		tokens = undefined;
		if (!signal.aborted) {
			show(pairingChanged === true ? { kind: "reconnect", pairingChanged } : { kind: "reconnect" });
		}
		if (current === undefined || current.pairingId === held.pairingId) {
			return;
		}
		try {
			await endSession(held, signal);
		} catch {
			// Reconnect is already visible if the server does not answer.
		}
		try {
			await clear(held.pairingId);
		} catch {
			// The next storage command retries the clear.
		}
	}

	async function install(saved: SavedSession, accessToken: string, signal: AbortSignal) {
		const current = await storeAndRead(saved);
		if (current?.pairingId === saved.pairingId && canRefresh(current)) {
			tokens = current.revision === saved.revision ? { ...current, accessToken } : current;
			show({ kind: tokens.accessToken === undefined ? "checking" : "connected" });
			return;
		}
		await loseOwnership(saved, current, signal, true);
	}

	async function connect() {
		if (phase.kind !== "disconnected" && phase.kind !== "reconnect") {
			return;
		}
		const previous = phase;
		const { signal } = lifetime;
		show({ kind: "connecting" });
		try {
			const current = await storage(async () => store.read());
			if (current && canRefresh(current)) {
				tokens = current;
				show({ kind: "checking" });
				return;
			}
			if (current) {
				await clear(current.pairingId, current.revision);
			}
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
				await install(saved, granted.accessToken, signal);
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
		const held = tokens;
		if (held?.pairingId !== pairingId) {
			throw accountChanged;
		}
		const current = await storage(async () => store.read());
		signal.throwIfAborted();
		if (current?.pairingId === pairingId) {
			if (current.revision > held.revision) {
				await refresh(held, signal);
			}
			return;
		}
		if (current === undefined && (await storage(async () => store.owns(pairingId)))) {
			return;
		}
		if (tokens === held) {
			await loseOwnership(held, current, signal);
		}
		throw accountChanged;
	}

	async function discard(old: SavedSession, signal: AbortSignal) {
		tokens = undefined;
		try {
			await clear(old.pairingId, old.revision);
		} finally {
			if (!signal.aborted) {
				show({ kind: "reconnect" });
			}
		}
	}

	async function sendRefresh(old: SavedSession, signal: AbortSignal) {
		const reply = await sessionDeadline(
			async (requestSignal) =>
				refreshHostSession({
					client,
					signal: requestSignal,
					body: { refreshToken: old.refreshToken },
				}),
			signal,
		);
		signal.throwIfAborted();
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

	async function spend(old: SavedSession, signal: AbortSignal) {
		try {
			if (await storage(async () => store.spend(old.pairingId, old.revision))) {
				spent.add(revisionOf(old));
				return true;
			}
		} catch {
			// Without an acknowledgment, the refresh must not be sent.
		}
		await loseOwnership(old, undefined, signal);
		return false;
	}

	async function renew(previous: SavedSession, signal: AbortSignal, followNewer = true) {
		const old = await storage(async () => store.read());
		signal.throwIfAborted();
		if (old && old.pairingId !== previous.pairingId) {
			await loseOwnership(previous, old, signal);
			return;
		}
		if (old === undefined || old.revision < previous.revision || !canRefresh(old)) {
			await discard(previous, signal);
			return;
		}
		if (old.revision > previous.revision) {
			tokens = old;
		}
		if (!(await spend(old, signal))) {
			return;
		}
		let refreshed;
		try {
			refreshed = await sendRefresh(old, signal);
		} catch {
			await discard(old, signal);
			signal.throwIfAborted();
			return;
		}
		if (refreshed.refreshToken === undefined) {
			tokens = { ...old, spent: true, accessToken: refreshed.accessToken };
			await clear(old.pairingId, old.revision);
			return;
		}
		const saved = {
			pairingId: old.pairingId,
			revision: old.revision + 1,
			refreshToken: refreshed.refreshToken,
		};
		const current = await storeAndRead(saved, old.revision);
		if (current && current.pairingId !== saved.pairingId) {
			await loseOwnership(saved, current, signal);
		} else if (current && canRefresh(current) && current.revision >= saved.revision) {
			if (current.revision === saved.revision && current.refreshToken === saved.refreshToken) {
				tokens = { ...current, accessToken: refreshed.accessToken };
			} else if (followNewer) {
				tokens = current;
				await renew(current, signal, false);
			} else {
				await loseOwnership(saved, current, signal);
			}
		} else {
			await discard(old, signal);
		}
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
			const reply = await request(
				async () => {
					if (tokens?.pairingId !== pairingId || tokens.accessToken === undefined) {
						throw accountChanged;
					}
					return send(tokens.accessToken, signal);
				},
				signal,
				{
					owner: { pairingId },
				},
			);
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
		try {
			await inFlightRefresh;
		} catch {
			// Logout accepts any secret in the family, including a spent one.
		}
		let reply;
		try {
			reply = await endSession(saved, lifetime.signal);
		} catch {
			// A request deadline still ends this panel's connection.
		}
		if (reply?.response && reply.response.status !== 204) {
			show(tokens ? previous : { kind: "reconnect" });
			throw new Error("Hephaestus did not sign out this editor.");
		}
		tokens = undefined;
		try {
			await clear(saved.pairingId);
		} finally {
			show({ kind: "disconnected" });
		}
	}

	return { restore, connect, cancelPairing, listTeams, getTeam, logout };
}
