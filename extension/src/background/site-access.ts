import { browser } from "@wxt-dev/browser";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";

import type { VisibleReference, WorkspaceListItem } from "~/api/types.gen";
import { providerAccessSchema } from "~/content/site-access-message";
import { originPattern, patternOrigin } from "~/shared/instance-url";
import type { SiteAccessEntry } from "~/shared/rpc";
import { WORK_PAGE_PROVIDERS } from "~/shared/work-url";

export const PROVIDER_SCRIPT_ID = "hephaestus-provider";
export const PROVIDER_SCRIPT_FILE = "content-scripts/provider.js";

/**
 * The pages the provider script should run on: every concrete origin the user granted, except the
 * instance itself — its own web app needs no review report. A wildcard grant (which the
 * extension never asks for) is not treated as consent to run everywhere.
 */
export function desiredMatches(granted: readonly string[], instanceOrigin?: string): string[] {
	const instancePattern = instanceOrigin === undefined ? undefined : originPattern(instanceOrigin);
	const concrete = granted.filter(
		(pattern) => patternOrigin(pattern) !== undefined && pattern !== instancePattern,
	);
	return [...new Set(concrete)].toSorted();
}

export async function grantedPatterns(): Promise<string[]> {
	const permissions = await browser.permissions.getAll();
	return permissions.origins ?? [];
}

/**
 * Makes the registered provider script match exactly the granted origins. Runs at startup and
 * whenever a grant is added or removed; losing a grant unregisters before anything else can run.
 */
let reconciliation: Promise<void> = Promise.resolve();
interface PageAccess {
	matches: readonly string[];
	pendingInjection: Set<string>;
}
let pageAccess: PageAccess = { matches: [], pendingInjection: new Set() };

/** Page acknowledgements are not part of committing a permission change. */
function updatePages(matches: string[], added: string[]): void {
	const next: PageAccess = {
		matches,
		// A superseded tab query must not consume the first injection owed to a newly granted site.
		pendingInjection: new Set(
			[...pageAccess.pendingInjection, ...added].filter((pattern) => matches.includes(pattern)),
		),
	};
	pageAccess = next;
	void updateOpenPages(next);
}

export async function reconcileProviderScript(instanceOrigin?: string): Promise<string[]> {
	const previous = reconciliation;
	const done = Promise.withResolvers<undefined>();
	reconciliation = done.promise;
	try {
		// Permission events may overlap startup. Read current grants only when this turn begins.
		await previous;
		return await reconcile(instanceOrigin);
	} finally {
		done.resolve(undefined);
	}
}

async function reconcile(instanceOrigin?: string): Promise<string[]> {
	const matches = desiredMatches(await grantedPatterns(), instanceOrigin);
	const registered = await browser.scripting.getRegisteredContentScripts({
		ids: [PROVIDER_SCRIPT_ID],
	});
	if (matches.length === 0) {
		if (registered.length > 0) {
			await browser.scripting.unregisterContentScripts({ ids: [PROVIDER_SCRIPT_ID] });
		}
		updatePages(matches, []);
		return matches;
	}
	const script = {
		id: PROVIDER_SCRIPT_ID,
		js: [PROVIDER_SCRIPT_FILE],
		matches,
		runAt: "document_idle" as const,
		allFrames: false,
		persistAcrossSessions: true,
		world: "ISOLATED" as const,
	};
	await (registered.length > 0
		? browser.scripting.updateContentScripts([script])
		: browser.scripting.registerContentScripts([script]));
	const previous = new Set(registered.flatMap((entry) => entry.matches ?? []));
	updatePages(
		matches,
		matches.filter((pattern) => !previous.has(pattern)),
	);
	return matches;
}

/**
 * Registering a script affects future documents only. Inject newly allowed sites into their current
 * top-level documents too; WXT invalidates any older copy if navigation raced the registration.
 * Revocation leaves injected scripts alive, so explicitly tell each existing copy to tear down.
 * An ungranted tab has no readable URL; it must receive the disabled state, never retain a panel.
 */
async function updateOpenPages(access: PageAccess): Promise<void> {
	try {
		const tabs = await browser.tabs.query({});
		if (access !== pageAccess) {
			return;
		}
		for (const tab of tabs) {
			if (tab.id === undefined) {
				continue;
			}
			const pattern =
				tab.url !== undefined && (tab.url.startsWith("https:") || tab.url.startsWith("http:"))
					? originPattern(new URL(tab.url).origin)
					: undefined;
			const enabled = pattern !== undefined && access.matches.includes(pattern);
			// tabs.sendMessage resolves with the recipient's response, not with delivery. Frozen pages
			// may never respond; neither another page nor a subsequent revocation may wait for that.
			void notifyPage(tab.id, enabled);
			if (enabled && access.pendingInjection.has(pattern)) {
				void injectPage(tab.id, pattern);
			}
		}
		access.pendingInjection.clear();
	} catch {
		// Browser shutdown can interrupt the tab inventory. Keep pending origins for the next pass.
	}
}

async function notifyPage(tabId: number, enabled: boolean, documentId?: string): Promise<void> {
	try {
		const message = providerAccessSchema.parse({ type: "hephaestus:provider-access", enabled });
		if (documentId === undefined) {
			await browser.tabs.sendMessage(tabId, message);
		} else {
			await browser.tabs.sendMessage(tabId, message, { documentId });
		}
	} catch {
		// Most tabs have no provider script; a targeted document may already have navigated away.
	}
}

async function injectPage(tabId: number, pattern: string): Promise<void> {
	try {
		const results = await browser.scripting.executeScript({
			target: { tabId, frameIds: [0] },
			files: [PROVIDER_SCRIPT_FILE],
			world: "ISOLATED",
		});
		// Chrome checks the host grant itself. If an already-dispatched injection nevertheless finishes
		// after exclusion/revocation, remove that exact document's UI, never a replacement document.
		await reconciliation;
		if (!pageAccess.matches.includes(pattern)) {
			for (const result of results) {
				void notifyPage(tabId, false, result.documentId);
			}
		}
	} catch {
		// The tab closed, navigated or lost its grant while the injection was in flight.
	}
}

/** Only the two supported page grammars may offer a Chrome grant. A host is an authority, never a URL or wildcard. */
function siteOrigin(reference: VisibleReference): string | undefined {
	const { host, provider, name, sourceKey } = reference.origin;
	if (
		reference.kind !== "tool" ||
		!WORK_PAGE_PROVIDERS.some((supported) => supported === provider) ||
		typeof name !== "string" ||
		!name.trim() ||
		typeof sourceKey !== "string" ||
		!sourceKey.trim() ||
		typeof host !== "string" ||
		host.includes("*") ||
		reference.traits?.some(({ code }) => code === "DISCONNECTED") === true
	) {
		return;
	}
	const address = URL.parse(`https://${host}`);
	if (!address || address.hostname.length > 254) {
		return;
	}
	// The server expands IPv6 groups and Chrome compresses them.
	return address.host === host.toLowerCase() || /^\[[\da-f:]+\](?::\d+)?$/iu.test(host)
		? address.origin
		: undefined;
}

/** One grant per site. The message link allowlist is unrelated to browser access. */
export function siteAccessEntries(
	workspaces: readonly WorkspaceListItem[],
	granted: readonly string[],
): SiteAccessEntry[] {
	const bySite = new Map<string, SiteAccessEntry>();
	for (const workspace of workspaces) {
		if (workspace.status !== "ACTIVE" || !Array.isArray(workspace.sites)) {
			continue;
		}
		const seen = new Set<string>();
		for (const reference of workspace.sites) {
			if (!isAvailableReference(reference)) {
				continue;
			}
			const origin = siteOrigin(reference);
			if (origin === undefined) {
				continue;
			}
			const key = `${reference.origin.provider} ${origin}`;
			if (seen.has(key)) {
				continue;
			}
			seen.add(key);
			const entry: SiteAccessEntry = bySite.get(origin) ?? {
				origin,
				sources: [],
				granted: granted.includes(originPattern(origin)),
			};
			const source = entry.sources.find(
				(site) => site.reference.origin.provider === reference.origin.provider,
			);
			if (source) {
				source.workspaces.push(workspace.displayName);
			} else {
				entry.sources.push({ reference, workspaces: [workspace.displayName] });
			}
			bySite.set(origin, entry);
		}
	}
	return [...bySite.values()].toSorted((a, b) => a.origin.localeCompare(b.origin));
}
