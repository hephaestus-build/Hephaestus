import { beforeEach, describe, expect, it, vi } from "vitest";

import type { WorkspaceListItem } from "~/api/types.gen";
import {
	desiredMatches,
	reconcileProviderScript,
	siteAccessEntries,
} from "~/background/site-access";
import { site } from "~/testing/references";

const browser = vi.hoisted(() => ({
	permissions: { getAll: vi.fn<() => Promise<{ origins: string[] }>>() },
	scripting: {
		getRegisteredContentScripts:
			vi.fn<() => Promise<{ id: string; matches: string[]; js: string[] }[]>>(),
		registerContentScripts: vi.fn<(entries: unknown) => Promise<void>>(),
		updateContentScripts: vi.fn<(entries: unknown) => Promise<void>>(),
		unregisterContentScripts: vi.fn<(filter: unknown) => Promise<void>>(),
		executeScript:
			vi.fn<(details: unknown) => Promise<{ documentId: string; frameId: number }[]>>(),
	},
	tabs: {
		query: vi.fn<() => Promise<{ id: number; url?: string }[]>>(),
		sendMessage:
			vi.fn<(tabId: number, message: unknown, options?: { documentId: string }) => Promise<void>>(),
	},
}));
vi.mock("@wxt-dev/browser", () => ({ browser }));

beforeEach(() => {
	vi.resetAllMocks();
	vi.mocked(browser.permissions.getAll).mockResolvedValue({ origins: [] });
	vi.mocked(browser.scripting.getRegisteredContentScripts).mockResolvedValue([]);
	vi.mocked(browser.tabs.query).mockResolvedValue([]);
	browser.scripting.executeScript.mockResolvedValue([]);
});

/** What Chrome lists as registered: the provider script, while it is. */
function registeredScripts(registered: boolean) {
	return registered
		? [
				{
					id: "hephaestus-provider",
					matches: ["https://github.com/*"],
					js: ["content-scripts/provider.js"],
				},
			]
		: [];
}

describe("reconcileProviderScript", () => {
	it("injects a new grant into already-open top-level documents without widening access", async () => {
		vi.mocked(browser.permissions.getAll).mockResolvedValue({ origins: ["https://github.com/*"] });
		vi.mocked(browser.tabs.query).mockResolvedValue([
			{
				id: 4,
				url: "https://github.com/org/repo/pull/1",
			},
			{
				id: 5,
				url: "https://unrelated.test/",
			},
		]);
		await reconcileProviderScript();
		expect(browser.scripting.registerContentScripts).toHaveBeenCalledWith([
			expect.objectContaining({ matches: ["https://github.com/*"], allFrames: false }),
		]);
		expect(browser.scripting.executeScript).toHaveBeenCalledExactlyOnceWith({
			target: { tabId: 4, frameIds: [0] },
			files: ["content-scripts/provider.js"],
			world: "ISOLATED",
		});
	});

	it("tears down an existing document whose revoked URL Chrome no longer exposes", async () => {
		vi.mocked(browser.scripting.getRegisteredContentScripts).mockResolvedValue([
			{
				id: "hephaestus-provider",
				matches: ["https://github.com/*"],
				js: ["content-scripts/provider.js"],
			},
		]);
		vi.mocked(browser.tabs.query).mockResolvedValue([{ id: 4 }]);
		await reconcileProviderScript();
		expect(browser.scripting.unregisterContentScripts).toHaveBeenCalledWith({
			ids: ["hephaestus-provider"],
		});
		expect(browser.tabs.sendMessage).toHaveBeenCalledWith(4, {
			type: "hephaestus:provider-access",
			enabled: false,
		});
		expect(browser.scripting.executeScript).not.toHaveBeenCalled();
	});

	it("does not let overlapping startup and revocation leave a revoked registration behind", async () => {
		let origins = ["https://github.com/*"];
		let registered = false;
		const entered = Promise.withResolvers<undefined>();
		const release = Promise.withResolvers<undefined>();
		browser.permissions.getAll.mockImplementation(async () => ({ origins }));
		browser.scripting.getRegisteredContentScripts.mockImplementation(async () =>
			registeredScripts(registered),
		);
		browser.scripting.registerContentScripts.mockImplementation(async () => {
			entered.resolve(undefined);
			await release.promise;
			registered = true;
		});
		browser.scripting.unregisterContentScripts.mockImplementation(async () => {
			registered = false;
		});
		const starting = reconcileProviderScript();
		await entered.promise;
		origins = [];
		const removing = reconcileProviderScript();
		release.resolve(undefined);
		await Promise.all([starting, removing]);
		expect(registered).toBe(false);
	});

	it("commits revoke and regrant even when every tab notification never responds", async () => {
		let origins = ["https://github.com/*"];
		let registered = false;
		browser.permissions.getAll.mockImplementation(async () => ({ origins }));
		browser.scripting.getRegisteredContentScripts.mockImplementation(async () =>
			registeredScripts(registered),
		);
		browser.scripting.registerContentScripts.mockImplementation(async () => {
			registered = true;
		});
		browser.scripting.unregisterContentScripts.mockImplementation(async () => {
			registered = false;
		});
		browser.tabs.query.mockResolvedValue([{ id: 4, url: "https://github.com/org/repo/pull/1" }]);
		const unanswered = Promise.withResolvers<undefined>();
		browser.tabs.sendMessage.mockImplementation(async () => unanswered.promise);
		await reconcileProviderScript();
		expect(registered).toBe(true);
		expect(browser.scripting.executeScript).toHaveBeenCalledOnce();
		origins = [];
		await reconcileProviderScript();
		expect(registered).toBe(false);
		expect(browser.tabs.sendMessage).toHaveBeenCalledWith(4, {
			type: "hephaestus:provider-access",
			enabled: false,
		});
		origins = ["https://github.com/*"];
		await reconcileProviderScript();
		expect(registered).toBe(true);
		expect(browser.scripting.executeScript).toHaveBeenCalledTimes(2);
		expect(browser.tabs.sendMessage.mock.calls.map((call) => call[1])).toStrictEqual([
			{ type: "hephaestus:provider-access", enabled: true },
			{ type: "hephaestus:provider-access", enabled: false },
			{ type: "hephaestus:provider-access", enabled: true },
		]);
	});

	it("ignores a stale tab inventory without losing the initial injection on a superseding pass", async () => {
		browser.permissions.getAll.mockResolvedValue({ origins: ["https://github.com/*"] });
		const inventory = Promise.withResolvers<{ id: number; url?: string }[]>();
		browser.tabs.query.mockReturnValueOnce(inventory.promise);
		await reconcileProviderScript();
		browser.scripting.getRegisteredContentScripts.mockResolvedValue([
			{
				id: "hephaestus-provider",
				matches: ["https://github.com/*"],
				js: ["content-scripts/provider.js"],
			},
		]);
		browser.tabs.query.mockResolvedValue([{ id: 4, url: "https://github.com/org/repo/pull/1" }]);
		await reconcileProviderScript();
		expect(browser.scripting.executeScript).toHaveBeenCalledOnce();
		inventory.resolve([{ id: 7, url: "https://github.com/org/repo/pull/2" }]);
		await inventory.promise;
		expect(browser.scripting.executeScript).toHaveBeenCalledOnce();
		expect(browser.tabs.sendMessage).not.toHaveBeenCalledWith(7, expect.anything());
	});

	it("does not inject or send an enabled message from a grant inventory completed after revocation", async () => {
		browser.permissions.getAll.mockResolvedValue({ origins: ["https://github.com/*"] });
		const inventory = Promise.withResolvers<{ id: number; url?: string }[]>();
		browser.tabs.query.mockReturnValueOnce(inventory.promise);
		await reconcileProviderScript();
		browser.permissions.getAll.mockResolvedValue({ origins: [] });
		browser.scripting.getRegisteredContentScripts.mockResolvedValue([
			{
				id: "hephaestus-provider",
				matches: ["https://github.com/*"],
				js: ["content-scripts/provider.js"],
			},
		]);
		browser.tabs.query.mockResolvedValue([{ id: 4 }]);
		await reconcileProviderScript();
		inventory.resolve([{ id: 4, url: "https://github.com/org/repo/pull/1" }]);
		await inventory.promise;
		expect(browser.scripting.executeScript).not.toHaveBeenCalled();
		expect(browser.tabs.sendMessage.mock.calls).toStrictEqual([
			[4, { type: "hephaestus:provider-access", enabled: false }],
		]);
	});

	it("tears down the exact late-injected document after exclusion without blocking registration", async () => {
		browser.permissions.getAll.mockResolvedValue({ origins: ["https://github.com/*"] });
		browser.tabs.query.mockResolvedValue([{ id: 4, url: "https://github.com/org/repo/pull/1" }]);
		const injected = Promise.withResolvers<{ documentId: string; frameId: number }[]>();
		browser.scripting.executeScript.mockReturnValueOnce(injected.promise);
		await reconcileProviderScript();
		browser.scripting.getRegisteredContentScripts.mockResolvedValue([
			{
				id: "hephaestus-provider",
				matches: ["https://github.com/*"],
				js: ["content-scripts/provider.js"],
			},
		]);
		// This origin remains granted for the configured instance, but must no longer host provider UI.
		await reconcileProviderScript("https://github.com");
		expect(browser.scripting.unregisterContentScripts).toHaveBeenCalledOnce();
		injected.resolve([{ documentId: "old-document", frameId: 0 }]);
		await vi.waitFor(() =>
			expect(browser.tabs.sendMessage).toHaveBeenCalledWith(
				4,
				{ type: "hephaestus:provider-access", enabled: false },
				{ documentId: "old-document" },
			),
		);
	});

	it("does not reinject unchanged grants when the worker wakes", async () => {
		vi.mocked(browser.permissions.getAll).mockResolvedValue({ origins: ["https://github.com/*"] });
		vi.mocked(browser.scripting.getRegisteredContentScripts).mockResolvedValue([
			{
				id: "hephaestus-provider",
				matches: ["https://github.com/*"],
				js: ["content-scripts/provider.js"],
			},
		]);
		vi.mocked(browser.tabs.query).mockResolvedValue([
			{
				id: 4,
				url: "https://github.com/org/repo/pull/1",
			},
		]);
		await reconcileProviderScript();
		expect(browser.tabs.sendMessage).toHaveBeenCalledWith(4, {
			type: "hephaestus:provider-access",
			enabled: true,
		});
		expect(browser.scripting.executeScript).not.toHaveBeenCalled();
	});
});

describe("desiredMatches", () => {
	it("runs on every concrete granted origin except the instance", () => {
		expect(
			desiredMatches(
				[
					"https://gitlab.example.test/*",
					"https://hephaestus.example.test/*",
					"https://github.com/*",
					"https://github.com/*",
				],
				"https://hephaestus.example.test",
			),
		).toStrictEqual(["https://github.com/*", "https://gitlab.example.test/*"]);
	});

	it("never treats a wildcard grant as consent to run everywhere", () => {
		expect(desiredMatches(["https://*/*", "<all_urls>"], undefined)).toStrictEqual([]);
	});

	it("is empty once the last grant is gone", () => {
		expect(desiredMatches([], "https://hephaestus.example.test")).toStrictEqual([]);
	});
});

function listed(
	slug: string,
	sites: WorkspaceListItem["sites"],
	status: WorkspaceListItem["status"] = "ACTIVE",
): WorkspaceListItem {
	return {
		accountLogin: slug,
		createdAt: "2026-01-01T00:00:00Z",
		displayName: `Workspace ${slug}`,
		id: slug.length,
		practicesEnabled: true,
		sites,
		activitySources: sites,
		workSources: sites,
		publishesPublicActivity: false,
		onlyOwner: false,
		linkHosts: [".example.test"],
		status,
		workspaceSlug: slug,
		workspaceAddress: `https://hephaestus.example.test/w/${slug}`,
	};
}

describe("siteAccessEntries", () => {
	it("keeps all sites of a workspace and one grant for a site shared by several connections", () => {
		const hub = site("GITHUB", "github.com");
		const lab = site("GITLAB", "gitlab.example.test:8443", "first");
		const alsoLab = site("GITLAB", "gitlab.example.test:8443", "second");
		expect(
			siteAccessEntries(
				[listed("a", [lab, hub, alsoLab]), listed("b", [alsoLab])],
				["https://github.com/*"],
			),
		).toStrictEqual([
			{
				origin: "https://github.com",
				sources: [{ reference: hub, workspaces: ["Workspace a"] }],
				granted: true,
			},
			{
				origin: "https://gitlab.example.test:8443",
				sources: [{ reference: lab, workspaces: ["Workspace a", "Workspace b"] }],
				granted: false,
			},
		]);
	});

	it("does not suggest grants from a suspended workspace, an unrelated tool or an unavailable site", () => {
		const hub = site("GITHUB", "github.com");
		expect(
			siteAccessEntries(
				[
					listed("paused", [hub], "SUSPENDED"),
					listed("chat", [site("SLACK", "chat.example.test")]),
					{ ...listed("empty", []), activitySources: [hub] },
					listed("hidden", [
						{ availability: "UNAVAILABLE" },
						{ ...hub, availability: "REMOVED" },
						{ ...hub, origin: { ...hub.origin, host: undefined } },
						{ ...hub, traits: [{ code: "DISCONNECTED", name: "Disconnected" }] },
						{ ...hub, kind: "scm.repository" },
					]),
				],
				[],
			),
		).toStrictEqual([]);
	});

	it("keeps the recorded port and matches Chrome's host grant on an IPv6 server", () => {
		const lab = site("GITLAB", "[2001:db8:0:0:0:0:0:1]:8443");
		expect(siteAccessEntries([listed("a", [lab])], ["https://[2001:db8::1]/*"])).toStrictEqual([
			{
				origin: "https://[2001:db8::1]:8443",
				sources: [{ reference: lab, workspaces: ["Workspace a"] }],
				granted: true,
			},
		]);
	});

	it.each([
		"",
		"https://lab.example.test",
		"*.example.test",
		"lab.example.test/path",
		"other@lab.example.test",
		"host:65536",
		"host?x",
		"host#fragment",
		"x".repeat(256),
	])("never turns an invalid authority into a permission for a different site (%s)", (host) => {
		expect(siteAccessEntries([listed("a", [site("GITLAB", host)])], [])).toStrictEqual([]);
	});
});
