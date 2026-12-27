import { type Client, createClient, createConfig } from "~/api/client";
import {
	getClientSignInConfiguration,
	getConsentStatus,
	getCurrentUser,
	getOwnDeliveredWorkFeedback,
	getWorkspace,
	listIdentityProviders,
	listOwnResults,
	listWorkspaces,
	logoutClientSession,
	refreshClientSession,
	requestReview,
	resolveReviewContext,
	resolveWorkAcrossWorkspaces,
} from "~/api/sdk.gen";
import type {
	ConsentStatus,
	CurrentUserView,
	DeliveredWorkFeedback,
	IdentityProviderView,
	OffsetPageDtoResultList,
	ReviewContext as ReviewContextDTO,
	ReviewRequestOutcome,
	WorkAcrossWorkspaces,
	Workspace,
	WorkspaceListItem,
} from "~/api/types.gen";
import {
	WorkerError,
	consentRequired,
	forbidden,
	network,
	server,
	signedOut,
	stale,
} from "~/background/errors";
import {
	type AccessGrant,
	type Credentials,
	type RefreshOutcome,
	type SessionRecord,
	type SessionStore,
	tokensSchema,
} from "~/background/session";
import { type ExtensionTooOld, extensionTooOldText } from "~/shared/server-version";

// An already open view can still send commands after another view learns of an upgrade.
// Keep discovery reachable so a rollback can lift the block.
export const extensionBlocks = new Map<string, ExtensionTooOld>();

export function requireSupportedExtension(origin: string): void {
	const mismatch = extensionBlocks.get(origin);
	if (mismatch !== undefined) {
		throw new WorkerError(
			"server",
			extensionTooOldText({ ...mismatch, instanceHost: new URL(origin).host }),
		);
	}
}

/**
 * A client per call, never a shared mutable one: the base URL and the bearer belong to the call.
 * `credentials: "omit"` keeps the browser's cookies for the instance out of every request — the
 * server refuses a client-session call that carries its auth cookie. `redirect: "error"` because no
 * API call is ever redirected, and following a 307 would re-send a refresh secret or a PKCE verifier
 * in its body to wherever the redirect points. Interactive sign-in is a navigation inside
 * `launchWebAuthFlow` and keeps its own redirects.
 */
export function clientFor(apiBase: string, token?: string): Client {
	requireSupportedExtension(new URL(apiBase).origin);
	return createApiClient(apiBase, token);
}

function createApiClient(apiBase: string, token?: string): Client {
	return createClient(
		createConfig({
			baseUrl: apiBase,
			credentials: "omit",
			cache: "no-store",
			redirect: "error",
			headers: token === undefined ? undefined : { Authorization: `Bearer ${token}` },
		}),
	);
}

interface CallResult<T> {
	data?: T;
	response?: Response;
}

/** Awaits one generated call, turning a thrown fetch (offline, DNS, CORS) into a coded error. */
async function send<T>(call: () => Promise<CallResult<T>>): Promise<CallResult<T>> {
	try {
		return await call();
	} catch (error) {
		if (error instanceof WorkerError) {
			throw error;
		}
		throw network();
	}
}

function body<T>(result: CallResult<T>): T {
	const status = result.response?.status ?? 0;
	if (status === 0) {
		throw network();
	}
	if (status === 428) {
		throw consentRequired();
	}
	if (status < 200 || status >= 300 || result.data === undefined) {
		throw server(status);
	}
	return result.data;
}

/** Like `body`, but a 404 is an answer: the caller decides what "not there" means. */
function bodyOrMissing<T>(result: CallResult<T>): T | undefined {
	return result.response?.status === 404 ? undefined : body(result);
}

/** Calls that need no session: discovery and the client-session lifecycle itself. */
export const publicApi = {
	runtimeConfig: async (origin: string, signal?: AbortSignal): Promise<unknown> =>
		body(
			await send(async () =>
				createApiClient(origin).get({
					url: "/.well-known/hephaestus.json",
					redirect: "error",
					signal,
				}),
			),
		),
	async identityProviders(apiBase: string): Promise<IdentityProviderView[]> {
		return body(await send(async () => listIdentityProviders({ client: clientFor(apiBase) })));
	},

	async isRegistered(apiBase: string, clientId: string): Promise<boolean> {
		const result = await send(async () =>
			getClientSignInConfiguration({ client: clientFor(apiBase), query: { clientId } }),
		);
		return body(result).registered;
	},

	async refresh(apiBase: string, refreshToken: string): Promise<RefreshOutcome> {
		let result: CallResult<unknown>;
		try {
			result = await refreshClientSession({ client: clientFor(apiBase), body: { refreshToken } });
		} catch {
			return { status: "unavailable" };
		}
		const status = result.response?.status ?? 0;
		if (status === 400 || status === 401) {
			return { status: "rejected" };
		}
		const tokens = tokensSchema.safeParse(result.data);
		return tokens.success ? { status: "ok", tokens: tokens.data } : { status: "unavailable" };
	},

	async revoke(apiBase: string, refreshToken: string): Promise<void> {
		try {
			await logoutClientSession({ client: clientFor(apiBase), body: { refreshToken } });
		} catch {
			// Offline sign-out is local: the session ends at its own deadline or on the next reuse.
		}
	},
};

/**
 * The signed-in half, built from one session snapshot: the base URL is the issuer the stored family
 * came from, never the instance configured at the moment of the call, so a bearer can only ever go to
 * the server that issued it. Every call reads the token under the generation the API was built with,
 * retries once after a 401 with a refreshed token, and checks the generation again before handing
 * anything back — a result that outlived a sign-out, an instance change or revoked site access is never
 * returned.
 */
export class AuthenticatedApi {
	readonly #apiBase: string;
	readonly #session: SessionStore;
	readonly #generation: number;

	private constructor(credentials: Credentials, session: SessionStore, generation: number) {
		this.#apiBase = credentials.issuer.apiBase;
		this.#session = session;
		this.#generation = generation;
	}

	/** `undefined` when the snapshot holds no credentials: nobody is signed in. */
	static fromSnapshot(
		snapshot: SessionRecord,
		session: SessionStore,
	): AuthenticatedApi | undefined {
		return snapshot.credentials === undefined
			? undefined
			: new AuthenticatedApi(snapshot.credentials, session, snapshot.generation);
	}

	get generation(): number {
		return this.#generation;
	}

	/** A grant this API may present: same view generation, same issuer. */
	#check(grant: AccessGrant | undefined): AccessGrant {
		if (grant === undefined) {
			throw signedOut();
		}
		if (grant.generation !== this.#generation || grant.issuer.apiBase !== this.#apiBase) {
			throw stale();
		}
		return grant;
	}

	async #call<T>(call: (client: Client) => Promise<CallResult<T>>): Promise<CallResult<T>> {
		const first = this.#check(await this.#session.access());
		let result = await send(async () => call(clientFor(this.#apiBase, first.token)));
		if (result.response?.status === 401) {
			const refreshed = this.#check(await this.#session.refresh(first));
			result = await send(async () => call(clientFor(this.#apiBase, refreshed.token)));
			if (result.response?.status === 401) {
				await this.#session.expire(refreshed);
				throw signedOut();
			}
		}
		await this.assertCurrent();
		return result;
	}

	/** Throws `stale` when anything a view may be showing has changed since this API was made. */
	async assertCurrent(): Promise<void> {
		if ((await this.#session.generation()) !== this.#generation) {
			throw stale();
		}
	}

	async currentUser(): Promise<CurrentUserView> {
		return body(await this.#call(async (client) => getCurrentUser({ client })));
	}

	async consent(): Promise<ConsentStatus> {
		return body(await this.#call(async (client) => getConsentStatus({ client })));
	}

	async workspaces(): Promise<WorkspaceListItem[]> {
		return body(await this.#call(async (client) => listWorkspaces({ client })));
	}

	async workspace(workspaceSlug: string): Promise<Workspace | undefined> {
		return bodyOrMissing(
			await this.#call(async (client) => getWorkspace({ client, path: { workspaceSlug } })),
		);
	}

	/**
	 * The account's workspaces that know the work at `url`, each with its review context and the
	 * reader's latest trace. The server bounds the answer to the account's active memberships.
	 * `undefined` on a server that has no such operation.
	 */
	async work(url: string): Promise<WorkAcrossWorkspaces | undefined> {
		return bodyOrMissing(
			await this.#call(async (client) => resolveWorkAcrossWorkspaces({ client, query: { url } })),
		);
	}

	/** What one workspace says about the work at `url`; `undefined` when it has no such work for the reader. */
	async resolve(workspaceSlug: string, url: string): Promise<ReviewContextDTO | undefined> {
		const result = await this.#call(async (client) =>
			resolveReviewContext({ client, path: { workspaceSlug }, query: { url } }),
		);
		const status = result.response?.status;
		// 400 is an unsupported or malformed page; to the reader it is the same "not here".
		if (status === 404 || status === 400) {
			return undefined;
		}
		// A 403 says nothing about the work, so `body` reports it as a failure, never as an absent record.
		return body(result);
	}

	/** The reader's own results on the item that a person can read, most actionable first. */
	async ownResults(
		workspaceSlug: string,
		itemId: string,
		size: number,
	): Promise<OffsetPageDtoResultList> {
		return body(
			await this.#call(async (client) =>
				listOwnResults({
					client,
					path: { workspaceSlug },
					query: { itemId, displayableOnly: true, sort: "ACTIONABILITY", size },
				}),
			),
		);
	}

	/** The comments Hephaestus recorded posting for the reader on the work. */
	async workFeedback(workspaceSlug: string, workUrl: string): Promise<DeliveredWorkFeedback> {
		return body(
			await this.#call(async (client) =>
				getOwnDeliveredWorkFeedback({ client, path: { workspaceSlug }, query: { url: workUrl } }),
			),
		);
	}

	/**
	 * Asks for a review. A 200 is an answer either way: `SUBMITTED` started one, `REFUSED` names why
	 * not. A refused ask is not an error, and nothing here asks twice.
	 */
	async requestReview(workspaceSlug: string, itemId: string): Promise<ReviewRequestOutcome> {
		const result = await this.#call(async (client) =>
			requestReview({ client, path: { workspaceSlug }, body: { itemId } }),
		);
		const status = result.response?.status;
		if (status === 403 || status === 404) {
			throw forbidden("Your account cannot request a review of this work.");
		}
		return body(result);
	}
}
