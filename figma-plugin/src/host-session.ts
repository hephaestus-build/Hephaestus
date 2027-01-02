import { createClient } from "./api/client/index.ts";
import {
	createHostPairing,
	deleteHostCapture,
	getHostBoardReview,
	listHostBoardReviews,
	listHostWorkflows,
	listHostWorkspaces,
	logoutHostSession,
	redeemHostPairing,
	refreshHostSession,
	requestHostBoardReview,
	submitHostCapture,
} from "./api/sdk.gen.ts";
import type {
	HostBoardCitation,
	HostBoardReview,
	HostBoardReviewRequest,
	HostBoardReviewStarted,
	HostBoardReviewSummary,
	HostCaptureRequest,
	HostCapturedVersion,
	HostWorkflowChoice,
	HostSessionRefresh,
	HostWorkspace,
	ProviderReference,
} from "./api/types.gen.ts";
import {
	createCodePair,
	isPairingId,
	pairingProblemSlug,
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
/** A submission carries up to 2.8 MB, and its request key makes a repeat safe. */
export const SUBMIT_TIMEOUT_MS = 120_000;
const MIN_RETRY_DELAY_MS = 1000;
const MAX_REFRESH_RETRY_DELAY_MS = 30_000;
const NOTICE_REQUIRED_TYPE =
	"https://docs.hephaestus.build/contributor/api-error-handling#notice-required";

interface Reply<T> {
	response?: Response;
	data?: T;
	error?: unknown;
}

interface RequestRules {
	expiresAt?: number;
	poll?: boolean;
	owner?: { pairingId: string };
	/** The caller gets a 429 at once and says when to try again, so a limit never holds the panel. */
	direct?: boolean;
}

interface CallRules {
	direct?: boolean;
	/** Ends the call while it is not sent yet. A call that is on its way still returns its answer. */
	cancel?: AbortSignal;
	timeout?: number;
}

interface Access {
	token: string;
	expiresAt: number;
}

type PanelSession = SavedSession & { access?: Access };

const revisionOf = (session: SavedSession) => `${session.pairingId}:${session.revision}`;

function hasAccess(
	value: unknown,
): value is Record<string, unknown> &
	Pick<HostSessionRefresh, "accessToken" | "accessTokenExpiresAt"> {
	return (
		isRecord(value) &&
		isText(value.accessToken) &&
		typeof value.accessTokenExpiresAt === "string" &&
		Number.isFinite(Date.parse(value.accessTokenExpiresAt))
	);
}

function accessOf(grant: Pick<HostSessionRefresh, "accessToken" | "accessTokenExpiresAt">): Access {
	return { token: grant.accessToken, expiresAt: Date.parse(grant.accessTokenExpiresAt) };
}

function isRefreshThrottled(response: Response | undefined): response is Response {
	// These refresh responses come from the limiter before the server uses the secret.
	return response?.status === 429 || response?.status === 503;
}

const isWorkspace = (value: unknown): value is HostWorkspace =>
	isRecord(value) &&
	isText(value.slug) &&
	isText(value.name) &&
	typeof value.boardReviews === "boolean" &&
	typeof value.managesPractices === "boolean";

const isOptionalText = (value: unknown) => value === undefined || typeof value === "string";

const isTime = (value: unknown) => typeof value === "string" && Number.isFinite(Date.parse(value));

const isListOf =
	<T>(valid: (value: unknown) => value is T) =>
	(value: unknown): value is T[] =>
		Array.isArray(value) && value.every(valid);

const isWorkflow = (value: unknown): value is HostWorkflowChoice =>
	isRecord(value) && isText(value.key) && isText(value.name);

const isCaptured = (value: unknown): value is HostCapturedVersion =>
	isRecord(value) && isText(value.versionId);

const isStarted = (value: unknown): value is HostBoardReviewStarted =>
	isRecord(value) && isText(value.reviewId);

function isFact(value: unknown): value is Record<string, unknown> {
	return isRecord(value) && isText(value.code) && isText(value.name);
}

function hasReferenceDetails(value: Record<string, unknown>) {
	return (
		isText(value.id) &&
		isText(value.kind) &&
		isRecord(value.origin) &&
		isText(value.origin.sourceKey) &&
		isText(value.origin.provider) &&
		isText(value.origin.name) &&
		isOptionalText(value.origin.host) &&
		isRecord(value.noun) &&
		isText(value.noun.one) &&
		isText(value.noun.many) &&
		isOptionalText(value.nativeLabel) &&
		isOptionalText(value.title) &&
		isOptionalText(value.path) &&
		isOptionalText(value.url) &&
		isOptionalText(value.avatarUrl)
	);
}

function isReference(value: unknown, place = false): value is ProviderReference {
	if (!isRecord(value)) {
		return false;
	}
	if (value.availability === "UNAVAILABLE") {
		return Object.keys(value).length === 1;
	}
	return (
		(value.availability === "AVAILABLE" ||
			(value.availability === "REMOVED" &&
				value.url === undefined &&
				value.avatarUrl === undefined)) &&
		hasReferenceDetails(value) &&
		(value.state === undefined ||
			(isFact(value.state) &&
				(value.state.observedAt === undefined || isTime(value.state.observedAt)))) &&
		(value.traits === undefined || isListOf(isFact)(value.traits)) &&
		(value.place === undefined || (!place && isReference(value.place, true)))
	);
}

const isSummary = (value: unknown): value is HostBoardReviewSummary =>
	isRecord(value) &&
	isText(value.reviewId) &&
	isReference(value.reference) &&
	isTime(value.createdAt) &&
	typeof value.statusText === "string" &&
	typeof value.closed === "boolean" &&
	(value.feedback === undefined ||
		(isRecord(value.feedback) &&
			typeof value.feedback.text === "string" &&
			isListOf(isText)(value.feedback.findingVersionIds)));

function isCitation(value: unknown): value is HostBoardCitation {
	return isRecord(value) && isText(value.elementId) && isOptionalText(value.label);
}

function isCheck(value: unknown): value is Record<string, unknown> {
	return (
		isRecord(value) &&
		isText(value.checkId) &&
		typeof value.question === "string" &&
		(value.outcome === undefined || isText(value.outcome)) &&
		typeof value.answerText === "string" &&
		isOptionalText(value.explanation) &&
		isListOf(isCitation)(value.citations)
	);
}

function isFinding(value: unknown): value is Record<string, unknown> {
	return (
		isRecord(value) &&
		isText(value.findingVersionId) &&
		(value.severity === undefined || isText(value.severity)) &&
		isOptionalText(value.severityText) &&
		typeof value.statement === "string" &&
		isOptionalText(value.explanation) &&
		isListOf(isCitation)(value.citations)
	);
}

const isReview = (value: unknown): value is HostBoardReview =>
	isRecord(value) &&
	isSummary(value.review) &&
	isOptionalText(value.checksText) &&
	isOptionalText(value.notReadText) &&
	isListOf(isCheck)(value.checks) &&
	isListOf(isFinding)(value.findings);

/** The answer to a deletion has no content. */
const isNothing = (_value: unknown): _value is unknown => true;

/** What a refused call tells the panel. `detail` is set only when the answer has the documented problem shape. */
export interface Problem {
	/** 0 when no answer arrived. */
	status: number;
	/** `not-sent` when the caller canceled the call before it left the panel. */
	slug?: string;
	detail?: string;
	retryAfterMs?: number;
}

export type Answer<T> = { ok: true; value: T } | { ok: false; problem: Problem };

function problemOf(response: Response, error: unknown, now: number): Problem {
	const { status } = response;
	const retryAfter = response.headers.get("Retry-After");
	// A problem without a `type` is one of the type `about:blank` (RFC 9457), and its detail counts as much.
	const documented =
		isRecord(error) &&
		isOptionalText(error.type) &&
		typeof error.title === "string" &&
		error.status === status &&
		typeof error.detail === "string";
	const slug = documented ? pairingProblemSlug(error) : undefined;
	const detail = documented && typeof error.detail === "string" ? error.detail : undefined;
	return {
		status,
		...(slug === undefined ? {} : { slug }),
		...(detail === undefined ? {} : { detail }),
		...(retryAfter === null ? {} : { retryAfterMs: retryDelay(retryAfter, now) }),
	};
}

function answered<T>(reply: Reply<unknown>, valid: (value: unknown) => value is T, now: number) {
	const { response } = reply;
	if (response === undefined) {
		throw new Error("Hephaestus did not answer.");
	}
	return response.ok
		? ({ ok: true, value: checked(reply, valid) } as const)
		: ({ ok: false, problem: problemOf(response, reply.error, now) } as const);
}

function checked<T>(reply: Reply<unknown>, valid: (value: unknown) => value is T): T {
	if (reply.response?.ok !== true || !valid(reply.data)) {
		throw new Error("Hephaestus did not return the expected response.");
	}
	return reply.data;
}

async function sessionDeadline<T>(
	send: (signal: AbortSignal) => Promise<T>,
	signal: AbortSignal,
	timeout = SESSION_REQUEST_TIMEOUT_MS,
) {
	signal.throwIfAborted();
	const deadline = new AbortController();
	const requestSignal = AbortSignal.any([signal, deadline.signal]);
	// oxlint-disable-next-line promise/avoid-new -- Bound the wait even if fetch does not settle on abort.
	const canceled = new Promise<never>((_resolve, reject) => {
		requestSignal.addEventListener("abort", () => reject(new Error("Session request stopped.")), {
			once: true,
		});
	});
	const timer = setTimeout(() => deadline.abort(), timeout);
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
	const notSent = new Error("The call was canceled before it was sent.");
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
		{ expiresAt = Infinity, poll = false, owner, direct = false }: RequestRules = {},
	) {
		let retry = false;
		for (;;) {
			signal.throwIfAborted();
			const time = now();
			const start = direct ? time : Math.max(time, rateLimitedUntil);
			if (start >= expiresAt) {
				throw new PairingExpiredError();
			}
			if (start > time) {
				await wait(Math.min(start - time, 2_147_483_647), signal);
				continue;
			}
			if (owner) {
				await requireCurrent(owner.pairingId, signal);
				if (!direct && rateLimitedUntil > now()) {
					continue;
				}
			}
			const reply = await send();
			signal.throwIfAborted();
			const { response } = reply;
			if (response?.status === 429 && !direct) {
				const delay = retryDelay(response.headers.get("Retry-After"), now());
				rateLimitedUntil = Math.max(
					rateLimitedUntil,
					now() + Math.max(poll ? MIN_RETRY_DELAY_MS : 0, delay),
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
		return readBack();
	}

	async function readBack() {
		let current;
		try {
			current = await storage(async () => store.read());
		} catch {
			// Without a read-back, ownership is unknown.
		}
		return current;
	}

	async function revoke(held: SavedSession, signal: AbortSignal) {
		try {
			await endSession(held, signal);
		} catch {
			// The server expires a session whose logout does not arrive.
		}
	}

	async function revokeAndClear(held: SavedSession, signal: AbortSignal) {
		await revoke(held, signal);
		try {
			await clear(held.pairingId);
		} catch {
			// The next storage command retries the clear.
		}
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
		await revokeAndClear(held, signal);
	}

	async function install(saved: SavedSession, access: Access, signal: AbortSignal) {
		const current = await storeAndRead(saved);
		if (current?.pairingId === saved.pairingId) {
			tokens = { ...current, access };
			show({ kind: "connected" });
			return;
		}
		if (!current) {
			await revokeAndClear(saved, signal);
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
				const problem = pairingProblemSlug(reply.error);
				if (status === 404 && problem === "pairing-unavailable") {
					break;
				}
				// 202: the member has not approved the request yet. Waiting is no error.
				if (status === 202 || (status === 409 && problem === "concurrent-modification")) {
					continue;
				}
				const granted = checked(reply, (value) => hasSessionTokens(value) && hasAccess(value));
				const saved = {
					pairingId,
					revision: 0,
					refreshToken: granted.refreshToken,
				};
				// The panel can no longer cancel once the server has redeemed the pairing.
				show({ kind: "connecting" });
				await install(saved, accessOf(granted), signal);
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
			if (current.revision > held.revision && tokens === held) {
				tokens = { ...current, access: held.access };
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
			if (old.spent === true && spent.has(revisionOf(old))) {
				// This panel received a grace reply. Its spent secret can still end the session.
				const current = await readBack();
				if (current?.pairingId !== old.pairingId || current.revision <= old.revision) {
					await revoke(old, signal);
				}
			}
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
		return reply;
	}

	async function spend(old: SavedSession) {
		try {
			if (await storage(async () => store.spend(old.pairingId, old.revision))) {
				spent.add(revisionOf(old));
				return true;
			}
		} catch {
			// Without an acknowledgment, the refresh must not be sent.
		}
		return false;
	}

	async function release(old: SavedSession) {
		try {
			if (await storage(async () => store.release(old))) {
				spent.delete(revisionOf(old));
				return true;
			}
		} catch {
			// A failed acknowledgment leaves the revision unavailable for retry.
		}
		return false;
	}

	async function waitToRefresh(
		old: SavedSession,
		response: Response,
		signal: AbortSignal,
		expiry: number,
		retryWithoutAccess: boolean,
	) {
		const delay = Math.min(
			MAX_REFRESH_RETRY_DELAY_MS,
			Math.max(MIN_RETRY_DELAY_MS, retryDelay(response.headers.get("Retry-After"), now())),
		);
		// A lost acknowledgment may leave another panel free to spend this revision.
		const released = await release(old);
		for (;;) {
			const remaining = expiry - now();
			if (remaining > 0) {
				await wait(Math.min(delay, remaining), signal);
			}
			signal.throwIfAborted();
			const current = await readBack();
			if (current && current.pairingId !== old.pairingId) {
				await loseOwnership(old, released ? current : undefined, signal);
				return false;
			}
			if (current && current.revision > old.revision) {
				if (canRefresh(current)) {
					return true;
				}
				if (released && expiry <= now()) {
					tokens = current;
					throw new Error("Another panel is refreshing this connection.");
				}
			}
			if (!released) {
				await loseOwnership(old, undefined, signal);
				return false;
			}
			if (expiry <= now()) {
				await revokeAndClear(old, signal);
				await loseOwnership(old, undefined, signal);
				return false;
			}
			const canRetry = current !== undefined && canRefresh(current);
			if (!current || (expiry === Infinity && (!retryWithoutAccess || !canRetry))) {
				throw new Error("Hephaestus could not check this connection yet.");
			}
			if (canRetry) {
				return true;
			}
		}
	}

	async function refreshAttempt(previous: PanelSession, signal: AbortSignal) {
		let retryWithoutAccess = true;
		for (;;) {
			const old = await storage(async () => store.read());
			signal.throwIfAborted();
			if (old && old.pairingId !== previous.pairingId) {
				await loseOwnership(previous, old, signal);
				return;
			}
			if (!old || old.revision < previous.revision || !canRefresh(old)) {
				await discard(previous, signal);
				return;
			}
			if (!(await spend(old))) {
				const current = await readBack();
				if (
					current?.pairingId === old.pairingId &&
					current.revision > old.revision &&
					canRefresh(current)
				) {
					continue;
				}
				await loseOwnership(old, current, signal);
				return;
			}
			let reply;
			try {
				reply = await sendRefresh(old, signal);
			} catch {
				await discard(old, signal);
				signal.throwIfAborted();
				return;
			}
			if (isRefreshThrottled(reply.response)) {
				if (
					!(await waitToRefresh(
						old,
						reply.response,
						signal,
						previous.access?.expiresAt ?? Infinity,
						retryWithoutAccess,
					))
				) {
					return;
				}
				retryWithoutAccess = false;
				continue;
			}
			try {
				const refreshed = checked(
					reply,
					(value): value is HostSessionRefresh =>
						hasAccess(value) &&
						typeof value.sessionExpiresAt === "string" &&
						Number.isFinite(Date.parse(value.sessionExpiresAt)) &&
						(value.refreshToken === undefined ||
							(isText(value.refreshToken) && value.refreshToken !== old.refreshToken)),
				);
				return { old, refreshed };
			} catch {
				await discard(old, signal);
				return;
			}
		}
	}

	async function renew(previous: PanelSession, signal: AbortSignal) {
		const result = await refreshAttempt(previous, signal);
		if (!result) {
			return;
		}
		const { old, refreshed } = result;
		const access = accessOf(refreshed);
		if (refreshed.refreshToken === undefined) {
			// A grace reply cannot advance or release the spent revision. Another panel may have the new secret.
			tokens = { ...old, spent: true, access };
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
		} else if (current && current.revision >= saved.revision) {
			tokens = { ...current, access };
		} else {
			await revokeAndClear(saved, signal);
			await loseOwnership(saved, undefined, signal);
		}
	}

	async function refresh(used: PanelSession, signal: AbortSignal) {
		inFlightRefresh ??= (async () => {
			// Publish the flight before any work can settle it.
			await Promise.resolve();
			try {
				await renew(used, signal);
				if (!signal.aborted && phase.kind === "checking" && tokens?.access !== undefined) {
					show({ kind: "connected" });
				}
			} finally {
				inFlightRefresh = undefined;
			}
		})();
		return inFlightRefresh;
	}

	async function withAccess<T>(
		send: (auth: string, signal: AbortSignal) => Promise<Reply<T>>,
		{ direct, cancel, timeout }: CallRules = {},
	): Promise<Reply<T> | undefined> {
		const used = tokens;
		if (!used || !hasConnection()) {
			return;
		}
		const { signal } = lifetime;
		const { pairingId } = used;
		const retryingNotice = phase === noticeState;
		async function call(session: PanelSession | undefined) {
			if (session?.pairingId !== pairingId || session.access === undefined) {
				return;
			}
			let sent: Access | undefined;
			const reply = await request(
				async () => {
					if (tokens?.pairingId !== pairingId || tokens.access === undefined) {
						throw accountChanged;
					}
					if (cancel?.aborted === true) {
						throw notSent;
					}
					sent = tokens.access;
					const { token } = sent;
					return sessionDeadline(
						async (requestSignal) => send(token, requestSignal),
						signal,
						timeout,
					);
				},
				signal,
				{ owner: { pairingId }, direct },
			);
			if (
				reply.response?.status === 428 &&
				isRecord(reply.error) &&
				reply.error.type === NOTICE_REQUIRED_TYPE
			) {
				show(noticeState);
				return;
			}
			if (reply.response?.ok === true && retryingNotice && phase === noticeState) {
				show({ kind: "connected" });
			}
			return { reply, sent };
		}

		async function finish(result: Awaited<ReturnType<typeof call>>) {
			if (result?.reply.response?.status === 401) {
				if (tokens?.pairingId === pairingId && tokens.access === result.sent) {
					await discard(tokens, signal);
				}
				return;
			}
			return result?.reply;
		}

		try {
			const needsAccessToken = used.access === undefined || used.access.expiresAt <= now();
			if (needsAccessToken) {
				await refresh(used, signal);
				signal.throwIfAborted();
			}
			const result = await call(tokens);
			if (result?.reply.response?.status === 401 && !needsAccessToken) {
				if (!retryingNotice && phase === noticeState) {
					return undefined;
				}
				if (tokens?.pairingId === pairingId && tokens.access === result.sent) {
					if (phase.kind !== "checking") {
						show({ kind: "checking" });
					}
					await refresh(tokens, signal);
				} else if (inFlightRefresh) {
					await inFlightRefresh;
				}
				return await finish(await call(tokens));
			}
			return await finish(result);
		} catch (error) {
			if (error === accountChanged) {
				return undefined;
			}
			// A sign-out ends the call with its own reason, not with the one of the request it stopped.
			signal.throwIfAborted();
			throw error;
		}
	}

	/** A call of the review flow: a refusal, a 429 and a cancellation are answers. */
	async function ask<T>(
		valid: (value: unknown) => value is T,
		send: (auth: string, signal: AbortSignal) => Promise<Reply<unknown>>,
		rules: Omit<CallRules, "direct"> = {},
	): Promise<Answer<T> | undefined> {
		try {
			const reply = await withAccess(send, { ...rules, direct: true });
			return reply && answered(reply, valid, now());
		} catch (error) {
			if (error === notSent) {
				return { ok: false, problem: { status: 0, slug: "not-sent" } };
			}
			throw error;
		}
	}

	async function listWorkspaces() {
		const reply = await withAccess(async (auth, signal) =>
			listHostWorkspaces({ client, auth, signal }),
		);
		return reply && checked(reply, isListOf(isWorkspace));
	}

	async function listWorkflows(workspaceSlug: string) {
		return ask(isListOf(isWorkflow), async (auth, signal) =>
			listHostWorkflows({ client, auth, signal, path: { workspaceSlug } }),
		);
	}

	async function submitBoard(
		workspaceSlug: string,
		body: HostCaptureRequest,
		cancel?: AbortSignal,
	) {
		return ask(
			isCaptured,
			async (auth, signal) =>
				submitHostCapture({ client, auth, signal, body, path: { workspaceSlug } }),
			{ cancel, timeout: SUBMIT_TIMEOUT_MS },
		);
	}

	async function requestReview(workspaceSlug: string, body: HostBoardReviewRequest) {
		return ask(isStarted, async (auth, signal) =>
			requestHostBoardReview({ client, auth, signal, body, path: { workspaceSlug } }),
		);
	}

	/** The reviews of the board that holds the key, the newest first. An unknown key has none. */
	async function listReviews(workspaceSlug: string, boardKey: string) {
		return ask(isListOf(isSummary), async (auth, signal) =>
			listHostBoardReviews({ client, auth, signal, path: { workspaceSlug, boardKey } }),
		);
	}

	async function readReview(workspaceSlug: string, boardKey: string, reviewId: string) {
		return ask(isReview, async (auth, signal) =>
			getHostBoardReview({ client, auth, signal, path: { workspaceSlug, boardKey, reviewId } }),
		);
	}

	/** Deletes every version that this account sent of the board. */
	async function deleteBoard(sourceKey: string) {
		return ask(isNothing, async (auth, signal) =>
			deleteHostCapture({ client, auth, signal, path: { sourceKey } }),
		);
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

	return {
		restore,
		connect,
		cancelPairing,
		listWorkspaces,
		listWorkflows,
		submitBoard,
		requestReview,
		listReviews,
		readReview,
		deleteBoard,
		logout,
	};
}

export type HostSession = ReturnType<typeof createHostSession>;
