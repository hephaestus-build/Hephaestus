import { isAvailableReference, isRemovedReference } from "@/lib/item-reference";
import type {
	DeliveredWorkFeedback,
	ItemRef,
	OffsetPageDtoResultList,
	ResultList,
	ReviewContext as ReviewContextDTO,
	WorkAcrossWorkspaces,
	WorkInWorkspace,
} from "~/api/types.gen";
import { consentRequired, stale, WorkerError } from "~/background/errors";
import type { InstanceConfig } from "~/background/storage";
import {
	couldNotAsk,
	type ResultPage,
	type ResultRow,
	type ReadyContext,
	type ReviewContext,
	type WorkComment,
	type WorkFeedback,
	type WorkspaceChoice,
} from "~/shared/review-context";
import { OLDEST_SERVER_VERSION, serverTooOldText } from "~/shared/server-version";
import { workLinks } from "~/shared/web-app-links";
import { parseWorkPage, type WorkPage } from "~/shared/work-url";

/** The slices of `AuthenticatedApi` that the reads use, so a test can stand in for the server. */
export interface SessionApi {
	readonly generation: number;
	assertCurrent: () => Promise<void>;
}

/**
 * One call answers for every workspace of the account: the server decides which of them know the
 * work. `undefined` on a server that has no such operation.
 */
export interface ContextApi extends SessionApi {
	work: (url: string) => Promise<WorkAcrossWorkspaces | undefined>;
}

/** What a section of the report asks of the one workspace it is about. */
export interface DetailsApi extends SessionApi {
	resolve: (slug: string, url: string) => Promise<ReviewContextDTO | undefined>;
	ownResults: (slug: string, itemId: string, size: number) => Promise<OffsetPageDtoResultList>;
	workFeedback: (slug: string, workUrl: string) => Promise<DeliveredWorkFeedback>;
}

/**
 * Shares one `work` read in flight per session generation and address, so views that ask at once
 * cost the server one read. No answer outlives its read, so the next ask sees what changed. An
 * action never joins one: it is checked against a read of its own.
 */
export class SharedWorkReads {
	readonly #pending = new Map<string, Promise<WorkAcrossWorkspaces | undefined>>();

	async work(api: ContextApi, url: string): Promise<WorkAcrossWorkspaces | undefined> {
		const key = `${api.generation} ${url}`;
		const pending = this.#pending.get(key) ?? api.work(url);
		this.#pending.set(key, pending);
		try {
			return await pending;
		} finally {
			if (this.#pending.get(key) === pending) {
				this.#pending.delete(key);
			}
		}
	}
}

export interface ContextEnvironment<TApi extends SessionApi = ContextApi> {
	instance: InstanceConfig;
	api: TApi;
	/** The tab's current address, read from Chrome at the moment of asking; never from a message. */
	tabUrl: (tabId: number) => Promise<string | undefined>;
	reads: SharedWorkReads;
	now: () => Date;
}

/** Reads the tab again and fails `stale` if it no longer shows the work the request began with. */
async function assertSamePage(
	env: ContextEnvironment<SessionApi>,
	tabId: number,
	page: WorkPage,
): Promise<void> {
	const current = parseWorkPage(await env.tabUrl(tabId));
	if (current?.canonicalUrl !== page.canonicalUrl) {
		throw stale();
	}
	await env.api.assertCurrent();
}

/** The work a request is about, and the check that the tab still shows it. */
interface Located {
	page: WorkPage;
	stillThere: () => Promise<void>;
}

export type ReadyItemContext = Omit<ReadyContext, "trace" | "fetchedAt">;

/** Which work a request is about, from the tab's actual address and nothing the frame says. */
async function locate(
	env: ContextEnvironment<SessionApi>,
	tabId: number,
): Promise<Located | undefined> {
	const page = parseWorkPage(await env.tabUrl(tabId));
	return page === undefined
		? undefined
		: { page, stillThere: async () => assertSamePage(env, tabId, page) };
}

/**
 * What Hephaestus knows about the work in one tab. The
 * address goes to the server once; it answers for each workspace of the account that knows the work.
 * Two workspaces that both know it are a choice for the reader — never silently the first.
 */
export async function resolveContext(
	env: ContextEnvironment,
	tabId: number,
	requestedSlug?: string,
): Promise<ReviewContext> {
	const resolved = await resolveLocated(env, tabId, requestedSlug, async (url) =>
		env.reads.work(env.api, url),
	);
	if (resolved.located === undefined) {
		return resolved.context;
	}
	const { context, located, entry } = resolved;
	await located.stillThere();
	// A trace that could not be read says nothing about whether the reader has a review.
	const trace = entry.traceUnavailable ? undefined : (entry.trace ?? null);
	return { ...context, trace, fetchedAt: env.now().toISOString() };
}

type LocatedContext =
	| { context: Exclude<ReviewContext, ReadyContext>; located?: never; entry?: never }
	| { context: ReadyItemContext; located: Located; entry: WorkInWorkspace };

/** A workspace that could not be asked may know the work, so it is never reported as not knowing it. */
function unreadable(workspaces: readonly WorkspaceChoice[]): WorkerError {
	return new WorkerError("server", `${couldNotAsk(workspaces)} Try again.`);
}

async function resolveLocated(
	env: ContextEnvironment,
	tabId: number,
	requestedSlug: string | undefined,
	read: ContextApi["work"],
): Promise<LocatedContext> {
	const located = await locate(env, tabId);
	if (located === undefined) {
		return { context: { status: "unsupported-page" } };
	}
	const { page } = located;
	const instanceHost = new URL(env.instance.origin).host;
	const answer = await read(page.canonicalUrl);
	await located.stillThere();
	if (answer === undefined) {
		return {
			context: { status: "server-too-old", instanceHost, oldestServer: OLDEST_SERVER_VERSION },
		};
	}
	const unavailable = answer.unavailable.map(({ slug, displayName }) => ({ slug, displayName }));
	const matches = answer.workspaces.flatMap((entry) =>
		entry.context.item == null ? [] : [{ entry, item: entry.context.item }],
	);
	if (matches.length === 0) {
		if (unavailable.length > 0) {
			throw unreadable(unavailable);
		}
		return { context: { status: "not-found", instanceHost } };
	}
	// The reader's chosen workspace is never swapped for another because it could not be asked.
	const chosenCouldNotBeAsked = unavailable.some((workspace) => workspace.slug === requestedSlug);
	const onlyMatch = matches.length === 1 && !chosenCouldNotBeAsked ? matches[0] : undefined;
	const chosen = matches.find((match) => match.entry.workspace.slug === requestedSlug) ?? onlyMatch;
	const choices = matches.map(({ entry }) => ({
		slug: entry.workspace.slug,
		displayName: entry.workspace.displayName,
	}));
	if (chosen === undefined) {
		return {
			context: {
				status: "choose-workspace",
				instanceHost,
				candidates: choices,
				unavailable,
			},
		};
	}
	const { entry, item } = chosen;
	const { workspace, context: dto } = entry;
	if (entry.trace !== undefined) {
		requireOnlyThisItem([entry.trace.item, entry.trace.review.item], item);
	}
	return {
		located,
		entry,
		context: {
			status: "ready",
			instanceHost,
			workspace: { slug: workspace.slug, displayName: workspace.displayName },
			alternatives: choices.filter((choice) => choice.slug !== workspace.slug),
			unavailable,
			item,
			requestAllowed: dto.requestAllowed,
			canInspectReviewDetails: dto.canInspectReviewDetails,
			links: workLinks(
				env.instance.webAppOrigin,
				workspace.slug,
				item,
				dto.canInspectReviewDetails,
			),
			pageUrl: page.canonicalUrl,
			view: page.view,
		},
	};
}

/** A resolved context, and the check that the tab still shows it — asked again before any reply. */
export interface ReadyFence {
	context: ReadyItemContext;
	stillShowing: () => Promise<void>;
}

/**
 * Resolves afresh in the requested workspace, for an action on the work. The returned fence re-reads
 * the tab immediately before replying, so an action never reaches work the tab has navigated away
 * from.
 */
export async function requireReady(
	env: ContextEnvironment,
	tabId: number,
	workspaceSlug: string,
): Promise<ReadyFence> {
	const { context, located } = await resolveLocated(env, tabId, workspaceSlug, async (url) =>
		env.api.work(url),
	);
	if (context.status === "consent-required") {
		throw consentRequired();
	}
	if (context.status === "server-too-old") {
		throw new WorkerError("server", serverTooOldText(context));
	}
	if (context.status === "choose-workspace") {
		// An action whose workspace could not be asked says so, and keeps its intent for another try.
		const chosen = context.unavailable.filter((workspace) => workspace.slug === workspaceSlug);
		if (chosen.length > 0) {
			throw unreadable(chosen);
		}
	}
	if (
		context.status !== "ready" ||
		context.workspace.slug !== workspaceSlug ||
		located === undefined
	) {
		throw stale();
	}
	return { context, stillShowing: located.stillThere };
}

/**
 * Asks the one workspace a section is about whether the work is there, before the section is read:
 * the reader's other workspaces have no part in it.
 */
async function requireWork(
	env: ContextEnvironment<DetailsApi>,
	tabId: number,
	workspaceSlug: string,
) {
	const located = await locate(env, tabId);
	if (located === undefined) {
		throw stale();
	}
	const pageUrl = located.page.canonicalUrl;
	const dto = await env.api.resolve(workspaceSlug, pageUrl);
	await located.stillThere();
	if (dto?.item == null) {
		throw stale();
	}
	return { item: dto.item, pageUrl, stillShowing: located.stillThere };
}

export const RESULT_PAGE_SIZE = 25;

// Invalid totals cannot prove that the downloaded page is complete.
function requiredTotal(total: number, returned: number): number {
	if (!Number.isSafeInteger(total) || total < returned || (returned === 0 && total !== 0)) {
		throw new WorkerError("server", "Hephaestus returned an incomplete answer. Try again.");
	}
	return total;
}

/** The workspace item ID and the provider record ID belong to different namespaces. */
export function itemTarget({ id, reference }: ItemRef) {
	return {
		itemId: id,
		reference:
			isAvailableReference(reference) || isRemovedReference(reference)
				? {
						availability: reference.availability,
						sourceKey: reference.origin.sourceKey,
						kind: reference.kind,
						id: reference.id,
					}
				: null,
	};
}

export function sameItem(target: ReturnType<typeof itemTarget>, item: ItemRef) {
	const current = itemTarget(item);
	return (
		current.itemId === target.itemId &&
		current.reference?.availability === target.reference?.availability &&
		current.reference?.sourceKey === target.reference?.sourceKey &&
		current.reference?.kind === target.reference?.kind &&
		current.reference?.id === target.reference?.id
	);
}

// Reject the whole answer if the server returns another item's records.
function requireOnlyThisItem(items: readonly (ItemRef | undefined)[], expected: ItemRef): void {
	const target = itemTarget(expected);
	if (!items.every((item) => item != null && sameItem(target, item))) {
		throw new WorkerError(
			"server",
			"Hephaestus returned records about different work, so the extension shows none of them. Open the work in Hephaestus instead.",
		);
	}
}

/**
 * Why a result cannot be checked against the work and when its capture read it. A server older than this
 * release sends neither, so the row says no reason rather than a wrong one.
 */
function unverifiable(
	row: Partial<Pick<ResultList, "unverifiableReason" | "capturedAt">>,
): Pick<ResultRow, "unverifiableReason" | "capturedAt"> {
	return { unverifiableReason: row.unverifiableReason, capturedAt: row.capturedAt };
}

/** The server's words for the outcome and severity. A server older than this release sends none. */
function labels(
	row: Partial<Pick<ResultList, "outcomeLabel" | "severityLabel">>,
): Pick<ResultRow, "outcomeLabel" | "severityLabel"> {
	return { outcomeLabel: row.outcomeLabel, severityLabel: row.severityLabel };
}

/**
 * The reader's own results on the work, most severe first, projected field by field. Everyone,
 * admins included, reads only their own here; every developer's are the web app's.
 */
export async function resultPage(
	env: ContextEnvironment<DetailsApi>,
	tabId: number,
	workspaceSlug: string,
): Promise<ResultPage> {
	const { item, stillShowing } = await requireWork(env, tabId, workspaceSlug);
	const answer = await env.api.ownResults(workspaceSlug, item.id, RESULT_PAGE_SIZE);
	const { content } = answer;
	requireOnlyThisItem(
		content.map((row) => row.item),
		item,
	);
	await stillShowing();
	return {
		rows: content.map((row) => ({
			...unverifiable(row),
			...labels(row),
			id: row.id,
			practiceName: row.practiceName,
			practiceSlug: row.practiceSlug,
			summary: row.summary,
			outcome: row.outcome,
			severity: row.severity,
			currentness: row.currentness,
			recordedAt: row.recordedAt,
			problems: row.problems.map((problem) => ({
				id: problem.id,
				severity: problem.severity,
				summary: problem.summary,
			})),
		})),
		total: requiredTotal(answer.totalElements, content.length),
		fetchedAt: env.now().toISOString(),
	};
}

/**
 * A comment address the report may link to: a comment anchor on one of this work's own pages, at the
 * work's origin — GitLab's `issues` and `work_items` addresses of one issue both count. Anything else
 * loses its link.
 */
function verifiedPermalink(permalink: string | undefined, pageUrl: string): string | undefined {
	if (permalink == null) {
		return undefined;
	}
	let url: URL;
	try {
		url = new URL(permalink);
	} catch {
		return undefined;
	}
	const page = parseWorkPage(url.href);
	const work = parseWorkPage(pageUrl);
	return page !== undefined &&
		work !== undefined &&
		url.hash.length > 1 &&
		page.origin === work.origin &&
		page.provider === work.provider &&
		page.repository === work.repository &&
		page.kind === work.kind &&
		page.number === work.number
		? url.href
		: undefined;
}

function newest(a: string, b: string): string {
	return Date.parse(b) > Date.parse(a) ? b : a;
}

/**
 * The comments Hephaestus recorded posting for the reader on the work, one per provider comment:
 * copies of several pieces of feedback that share a summary edited in place are one comment, with
 * every practice any of them named. The answer must be about this work; a comment link must lead to
 * this work's pages. The provider's comment handles stay in the worker.
 */
export async function workFeedback(
	env: ContextEnvironment<DetailsApi>,
	tabId: number,
	workspaceSlug: string,
): Promise<WorkFeedback> {
	const { item, pageUrl, stillShowing } = await requireWork(env, tabId, workspaceSlug);
	const answer = await env.api.workFeedback(workspaceSlug, pageUrl);
	requireOnlyThisItem([answer.item], item);
	await stillShowing();
	const comments = new Map<string, WorkComment & { names: Map<string, string> }>();
	for (const feedback of answer.feedback) {
		for (const copy of feedback.copies) {
			const { kind, externalRef } = copy;
			// Only a comment on the work itself is one the reader can go to; no handle identifies none.
			if (kind === "CHAT_TURN" || externalRef == null || externalRef.trim() === "") {
				continue;
			}
			const comment = comments.get(externalRef) ?? {
				kind,
				path: copy.path ?? undefined,
				side: copy.side ?? undefined,
				startLine: copy.startLine ?? undefined,
				endLine: copy.endLine ?? undefined,
				permalink: verifiedPermalink(copy.externalUrl, pageUrl),
				postedAt: copy.postedAt,
				practices: [],
				names: new Map<string, string>(),
			};
			for (const practice of feedback.practices) {
				comment.names.set(practice.slug, practice.name);
			}
			comment.permalink ??= verifiedPermalink(copy.externalUrl, pageUrl);
			comment.postedAt = newest(comment.postedAt, copy.postedAt);
			comments.set(externalRef, comment);
		}
	}
	return {
		comments: [...comments.values()].map(({ names, ...comment }) => ({
			...comment,
			practices: [...names.values()].toSorted((a, b) => a.localeCompare(b)),
		})),
		fetchedAt: env.now().toISOString(),
	};
}
