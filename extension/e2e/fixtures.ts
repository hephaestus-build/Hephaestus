import { once } from "node:events";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";

import {
	type BrowserContext,
	chromium,
	expect,
	type Frame,
	type Page,
	test as base,
	type Worker,
} from "@playwright/test";
import { z } from "zod";

import { required } from "~/testing/required";

import {
	gitHubIssue,
	gitHubPullRequest,
	gitHubPullRequestChanges,
	gitHubPullRequestFiles,
	gitHubRepositoryHome,
	gitHubWorkList,
	GITHUB_ORIGIN,
	gitLabMergeRequest,
	GITLAB_ORIGIN,
	gitLabWorkItem,
	gitLabWorkList,
} from "./provider-pages.ts";

// The Chrome APIs the suite reads, inside the extension's own contexts.
declare const chrome: {
	scripting: { getRegisteredContentScripts: () => Promise<unknown[]> };
	tabs: { query: (query: { url: string }) => Promise<{ id?: number }[]> };
	runtime: {
		sendMessage: (message: unknown) => Promise<unknown>;
		getContexts: (filter: { contextTypes: string[] }) => Promise<{ documentUrl?: string }[]>;
	};
	permissions: { remove: (permissions: { origins: string[] }) => Promise<boolean> };
};

export const EXTENSION_ID = "ijkajblcbajjpjbknfgdiiiljipafiko";
const BUNDLE = path.resolve(import.meta.dirname, "../.output/chrome-mv3-e2e");

/** The real Hephaestus server under the `e2e` profile; it serves its API under `/api`. */
export const SERVER_URL = process.env.E2E_SERVER_URL ?? "http://127.0.0.1:8080";
/** Only used for links out; the suite never loads it. */
export const WEB_APP_URL = process.env.E2E_WEB_APP_URL ?? "http://localhost:4200";

async function fulfilProviders(page: Page): Promise<void> {
	await page.route(`${GITLAB_ORIGIN}/**`, async (route) => {
		const url = new URL(route.request().url());
		let body: string;
		if (url.pathname.endsWith("/-/merge_requests")) {
			body = gitLabWorkList("merge_requests");
		} else if (/\/-\/(?:issues|work_items)$/u.test(url.pathname)) {
			body = gitLabWorkList(url.pathname.endsWith("/work_items") ? "work_items" : "issues");
		} else if (/\/-\/(?:issues|work_items)\//u.test(url.pathname)) {
			body = gitLabWorkItem("Login screen is missing");
		} else {
			body = gitLabMergeRequest(
				"Add the login screen",
				url.pathname.endsWith("/diffs") ? "changes" : "overview",
			);
		}
		await route.fulfill({ contentType: "text/html", body });
	});
	await page.route(`${GITHUB_ORIGIN}/**`, async (route) => {
		const url = new URL(route.request().url());
		let body = gitHubRepositoryHome();
		if (/\/(?:pulls|issues)$/u.test(url.pathname)) {
			body = gitHubWorkList(url.pathname.endsWith("/pulls") ? "pull" : "issues");
		} else if (/\/pull\/\d+\/changes$/u.test(url.pathname)) {
			body = gitHubPullRequestChanges("Fix the flaky test");
		} else if (/\/pull\/\d+\/files$/u.test(url.pathname)) {
			body = gitHubPullRequestFiles("Fix the flaky test");
		} else if (/\/pull\/\d+$/u.test(url.pathname)) {
			body = gitHubPullRequest("Fix the flaky test");
		} else if (/\/issues\/\d+$/u.test(url.pathname)) {
			body = gitHubIssue("The test is flaky");
		}
		await route.fulfill({ contentType: "text/html", body });
	});
}

/**
 * A tab for the fixture provider pages, which it serves itself. The routes belong to the tab: a context route
 * also intercepts the windows the extension opens, and Playwright can leave their requests paused.
 */
export async function providerPage(context: BrowserContext): Promise<Page> {
	const page = await context.newPage();
	await fulfilProviders(page);
	return page;
}

const profiles = new WeakMap<BrowserContext, string>();

/**
 * Runs `use` on the extension page that the worker opened in its own window, once Chrome has loaded it. Playwright attaches to a
 * new window while Chrome creates it. When the worker navigates the window during that attach, Playwright can miss
 * the commit and never report the page, although the page loads and runs. A second connection attaches to the
 * loaded window instead.
 */
export async function withExtensionWindow(
	context: BrowserContext,
	worker: Worker,
	address: RegExp,
	use: (window: Page) => Promise<void>,
): Promise<void> {
	await expect
		.poll(async () => {
			const tabs = await worker.evaluate(async () =>
				chrome.runtime.getContexts({ contextTypes: ["TAB"] }),
			);
			return tabs.some((tab) => tab.documentUrl !== undefined && address.test(tab.documentUrl));
		})
		.toBe(true);
	const profile = required(profiles.get(context), "browser profile");
	// Chrome writes the port it chose for `--remote-debugging-port=0` to this file.
	const activePort = await readFile(path.join(profile, "DevToolsActivePort"), "utf8");
	const port = required(activePort.split("\n")[0], "DevTools port");
	const devtools = await chromium.connectOverCDP(`http://127.0.0.1:${port}`);
	try {
		await use(
			required(
				devtools
					.contexts()
					.flatMap((connected) => connected.pages())
					.find((page) => address.test(page.url())),
				"extension window",
			),
		);
	} finally {
		await devtools.close();
	}
}

const targetMessage = z.object({
	method: z.string(),
	params: z
		.object({
			targetInfo: z.object({ targetId: z.string(), type: z.string(), url: z.string() }).optional(),
			targetId: z.string().optional(),
			status: z.string().optional(),
		})
		.optional(),
});

/**
 * Records the browser's target lifecycle (created, changed, destroyed and crashed) with the time of each, and
 * the marks the test adds. Its own DevTools connection only discovers targets and attaches to none, so it
 * pauses and changes nothing. A second Playwright connection would attach to every page.
 */
export async function recordBrowserTargets(context: BrowserContext) {
	const profile = required(profiles.get(context), "browser profile");
	// Chrome writes the port and then the browser target's path to this file.
	const activePort = await readFile(path.join(profile, "DevToolsActivePort"), "utf8");
	const [port, browserPath] = activePort.split("\n");
	const socket = new WebSocket(
		`ws://127.0.0.1:${required(port, "DevTools port")}${required(browserPath, "DevTools browser path")}`,
	);
	const started = Date.now();
	const lines: string[] = [];
	const record = (line: string) => {
		lines.push(`+${Date.now() - started}ms ${line}`);
	};
	socket.addEventListener("message", ({ data }) => {
		const message = targetMessage.safeParse(JSON.parse(String(data)));
		if (!message.success || message.data.params === undefined) {
			return;
		}
		const { targetInfo, targetId, status } = message.data.params;
		const target =
			targetInfo === undefined
				? targetId
				: `${targetInfo.targetId} ${targetInfo.type} ${targetInfo.url}`;
		record(`${message.data.method} ${target ?? ""}${status === undefined ? "" : ` ${status}`}`);
	});
	// `once` on an EventTarget never rejects, so the event that loses the race leaves nothing unhandled.
	const settled = async (event: "open" | "error") => {
		await once(socket, event);
		return event;
	};
	if ((await Promise.race([settled("open"), settled("error")])) === "error") {
		throw new Error("No DevTools connection for the target record");
	}
	socket.send(
		JSON.stringify({ id: 1, method: "Target.setDiscoverTargets", params: { discover: true } }),
	);
	return {
		mark: record,
		/** Stops recording and returns one line per event. */
		stop(): string {
			socket.close();
			return lines.join("\n");
		},
	};
}

export const test = base.extend<{ context: BrowserContext; worker: Worker }>({
	// oxlint-disable-next-line no-empty-pattern -- Playwright reads a fixture's dependencies from this pattern; it has none.
	context: async ({}, use) => {
		const profile = await mkdtemp(path.join(os.tmpdir(), "hephaestus-extension-"));
		const context = await chromium.launchPersistentContext(profile, {
			channel: "chromium",
			args: [
				`--disable-extensions-except=${BUNDLE}`,
				`--load-extension=${BUNDLE}`,
				"--remote-debugging-port=0",
			],
		});
		profiles.set(context, profile);
		// The worker registers the provider script for the granted origins as it starts; a page
		// opened before that would never get it.
		const worker = context.serviceWorkers()[0] ?? (await context.waitForEvent("serviceworker"));
		await expect
			.poll(
				async () =>
					worker.evaluate(async () => {
						const scripts = await chrome.scripting.getRegisteredContentScripts();
						return scripts.length;
					}),
				{ timeout: 30_000 },
			)
			.toBe(1);
		await use(context);
		await context.close();
		await rm(profile, { recursive: true, force: true });
	},
	worker: async ({ context }, use) => {
		const worker = context.serviceWorkers()[0] ?? (await context.waitForEvent("serviceworker"));
		await use(worker);
	},
});

export const OPTIONS_URL = `chrome-extension://${EXTENSION_ID}/options.html`;

export async function signIn(
	context: BrowserContext,
	username: string,
	{ admin }: { admin: boolean },
): Promise<Page> {
	const options = await context.newPage();
	await options.goto(OPTIONS_URL);
	await options.getByText("Use a self-hosted instance", { exact: true }).click();
	await options.getByLabel("Hephaestus address").fill(SERVER_URL);
	await options.getByLabel(/Web app address/u).fill(WEB_APP_URL);
	await options.getByRole("button", { name: "Connect instance" }).click();
	await options.getByLabel("User name").fill(username);
	if (admin) {
		await options.getByRole("checkbox", { name: "Instance admin" }).check();
	}
	await options.getByRole("button", { name: "Sign in as developer" }).click();
	await expect(options.getByRole("button", { name: "Sign out" })).toBeVisible();
	return options;
}

/** The id of the tab showing `url`, read inside the worker. */
export async function tabIdOf(worker: Worker, url: string): Promise<number> {
	const id = await worker.evaluate(async (address) => {
		const [tab] = await chrome.tabs.query({ url: address });
		return tab?.id;
	}, url);
	if (id === undefined) {
		throw new Error(`No tab shows ${url}`);
	}
	return id;
}

/** The report's host in the provider page. */
export function reportHost(page: Page) {
	return page.locator("hephaestus-report");
}

function isReportFrame(candidate: Frame): boolean {
	return (
		candidate.url().startsWith("chrome-extension://") &&
		new URL(candidate.url()).pathname === "/inline.html"
	);
}

/** The report's extension frame, once the report is in the page. */
export async function reportFrame(page: Page): Promise<Frame> {
	await expect.poll(() => page.frames().some(isReportFrame)).toBe(true);
	const frame = page.frames().find(isReportFrame);
	if (frame === undefined) {
		throw new Error("The report's frame did not load");
	}
	return frame;
}

/** Opens the report's details in its frame, as the reader does, and returns the frame. */
export async function openInline(page: Page): Promise<Frame> {
	const frame = await reportFrame(page);
	const toggle = frame.getByRole("heading", { level: 2 }).getByRole("button");
	if ((await toggle.getAttribute("aria-expanded")) !== "true") {
		// Playwright checks the target in each frame's DOM, but Chromium routes pointer input to the out-of-process
		// report frame by the page's last drawn frame. Right after the page scrolls or moves the report, a click lands
		// where the report was drawn. The click waits for a pointer move that reached the toggle after this check began:
		// a hover state can be left over from before the page moved, and a move to an unchanged point fires nothing.
		let position = { x: 12, y: 12 };
		await expect
			.poll(
				async () => {
					position = { x: position.x === 12 ? 13 : 12, y: 12 };
					await toggle.evaluate((element) => {
						element.dataset.pointerReached = "false";
						element.addEventListener(
							"pointermove",
							() => {
								element.dataset.pointerReached = "true";
							},
							{ once: true },
						);
					});
					await toggle.hover({ position });
					return toggle.evaluate((element) => element.dataset.pointerReached);
				},
				{ message: "pointer input reaches the report's toggle" },
			)
			.toBe("true");
		await toggle.evaluate((element) => {
			delete element.dataset.pointerReached;
		});
		await toggle.click({ position });
	}
	await expect(toggle).toHaveAttribute("aria-expanded", "true");
	return frame;
}

/** The report's box in the page: the host the page lays out, around the frame. */
export async function reportBox(page: Page): Promise<{ top: number; height: number }> {
	return reportHost(page).evaluate((element) => {
		const box = element.getBoundingClientRect();
		return { top: box.top, height: box.height };
	});
}

/** The report's height in the page. */
export async function reportHeight(page: Page): Promise<number> {
	const { height } = await reportBox(page);
	return height;
}

/** Where a provider element is on screen, to prove what the report moves and what it does not. */
export async function boxOf(
	page: Page,
	selector: string,
): Promise<{ top: number; height: number }> {
	return page
		.locator(selector)
		.first()
		.evaluate((element) => {
			const box = element.getBoundingClientRect();
			return { top: box.top, height: box.height };
		});
}

/**
 * Observe only review mutations: a review request, a review cancellation, and a feedback retry or
 * decision. Navigation and reads must never send one.
 */
export function watchReviewMutations(context: BrowserContext): string[] {
	const requests: string[] = [];
	context.on("request", (request) => {
		const url = new URL(request.url());
		if (
			url.origin === SERVER_URL &&
			request.method() !== "GET" &&
			/\/practices\/(?:review-requests|reviews\/[^/]+\/cancel|reviews\/feedback\/[^/]+\/(?:retry|decisions))$/u.test(
				url.pathname,
			)
		) {
			requests.push(`${request.method()} ${url.pathname}`);
		}
	});
	return requests;
}

/** Sends one RPC from an extension page or frame, as that surface. */
export async function sendAs(
	surface: Page | Frame,
	message: Record<string, unknown>,
): Promise<unknown> {
	return surface.evaluate(async (request) => chrome.runtime.sendMessage(request), message);
}

/** Asks Chrome to remove a host permission from an extension page; the answer or the error. */
export async function removeSite(page: Page, pattern: string): Promise<string> {
	return page.evaluate(async (origin) => {
		try {
			return String(await chrome.permissions.remove({ origins: [origin] }));
		} catch (error) {
			return error instanceof Error ? error.message : "error";
		}
	}, pattern);
}

export interface Hold {
	/** Every response ready to deliver, in completion order. */
	hits: string[];
	/** Delivers the held responses and waits for the intercepted requests to finish. */
	release: () => Promise<void>;
}

/**
 * Holds matching responses after the real server answers. Signing out while they are held must
 * discard the old private data, even though those requests were authorized before revocation.
 * With `workUrl`, only reads about that provider page are held, so a read about other work passes.
 */
export async function holdServer(
	context: BrowserContext,
	pathPattern: RegExp,
	workUrl?: string,
): Promise<Hold> {
	const gate = Promise.withResolvers<undefined>();
	const hits: string[] = [];
	const deliveries: Promise<undefined>[] = [];
	await context.route(`${SERVER_URL}/**`, async (route) => {
		const { pathname, searchParams } = new URL(route.request().url());
		if (
			!pathPattern.test(pathname) ||
			(workUrl !== undefined && searchParams.get("url") !== workUrl)
		) {
			await route.fallback();
			return;
		}
		const delivered = Promise.withResolvers<undefined>();
		deliveries.push(delivered.promise);
		try {
			const response = await route.fetch();
			hits.push(pathname);
			await gate.promise;
			await route.fulfill({ response });
		} catch {
			// The page that asked is gone; nobody is waiting for the answer.
		} finally {
			delivered.resolve(undefined);
		}
	});
	return {
		hits,
		async release() {
			gate.resolve(undefined);
			await Promise.all(deliveries);
		},
	};
}

/** Counts, and passes through, the requests to the server whose path matches. */
export async function watchServer(
	context: BrowserContext,
	pathPattern: RegExp,
): Promise<{ paths: string[]; bodies: unknown[] }> {
	const seen = { paths: [] as string[], bodies: [] as unknown[] };
	await context.route(`${SERVER_URL}/**`, async (route) => {
		const { pathname } = new URL(route.request().url());
		if (!pathPattern.test(pathname)) {
			await route.fallback();
			return;
		}
		const index = seen.paths.push(pathname) - 1;
		const response = await route.fetch();
		seen.bodies[index] = await response.json().catch(() => undefined);
		await route.fulfill({ response });
	});
	return seen;
}

/**
 * Stops the extension's service worker the way Chrome does when it goes idle, and returns once Chrome reports it
 * stopped. It waits on the worker's state, not on its target: Chrome keeps the target id when the worker starts
 * again, and a `Target.getTargets` call while the worker's target closes can wait forever. The CDP session is left
 * to end with its page for the same reason.
 *
 * On a timeout, the error lists every state that Chrome reported for the extension's versions, in order.
 */
export async function stopWorker(context: BrowserContext, page: Page): Promise<void> {
	const session = await context.newCDPSession(page);
	let running: string | undefined;
	let stopRequested = false;
	let stopped = false;
	const enabledAt = Date.now();
	const reported: string[] = [];
	const report = (entry: string) => {
		reported.push(`+${Date.now() - enabledAt}ms ${entry}`);
	};
	session.on("ServiceWorker.workerVersionUpdated", ({ versions }) => {
		for (const version of versions) {
			if (!version.scriptURL.startsWith(`chrome-extension://${EXTENSION_ID}/`)) {
				continue;
			}
			report(`version ${version.versionId} ${version.runningStatus}`);
			if (version.runningStatus === "running") {
				running = version.versionId;
			}
			// Latched: the next page that needs the worker can start it again before the poll reads this.
			if (stopRequested && version.versionId === running && version.runningStatus === "stopped") {
				stopped = true;
			}
		}
	});
	// Enabling reports each version's current state.
	await session.send("ServiceWorker.enable");
	await expect
		.poll(() => running, { message: "The extension's service worker is running" })
		.toBeDefined();
	const versionId = required(running, "the running service worker version");
	stopRequested = true;
	report(`stop ${versionId} requested`);
	await session.send("ServiceWorker.stopWorker", { versionId });
	report(`stop ${versionId} accepted`);
	try {
		await expect
			.poll(() => stopped, { message: "The extension's service worker stopped" })
			.toBe(true);
	} catch (error) {
		const states = reported.join(", ");
		throw new Error(`The extension's service worker did not report stopped: ${states}`, {
			cause: error,
		});
	}
}

export async function serverAvailable(): Promise<boolean> {
	try {
		const response = await fetch(`${SERVER_URL}/api/identity-providers`);
		return response.ok;
	} catch {
		return false;
	}
}

const consentStatus = z.object({
	noticeVersion: z.string(),
	researchOrganization: z.string().nullish(),
});

/**
 * Accepts the current notice for a developer the way the web app does, so the suite can show both
 * the consent-required state and what follows it. Dev login answers with the web app's cookie; its
 * value is an ordinary bearer token, which keeps these calls out of the cookie CSRF check.
 */
export async function acceptNotice(username: string, { admin }: { admin: boolean }): Promise<void> {
	const login = await fetch(`${SERVER_URL}/api/auth/dev-login`, {
		method: "POST",
		headers: { "content-type": "application/json" },
		body: JSON.stringify({ username, admin }),
	});
	const token = /HEPHAESTUS_AT=(?<token>[^;]+)/u.exec(login.headers.get("set-cookie") ?? "")?.groups
		?.token;
	if (!login.ok || token === undefined) {
		throw new Error(`Dev login for ${username} failed with ${login.status}`);
	}
	const authorization = { authorization: `Bearer ${token}` };
	const consent = await fetch(`${SERVER_URL}/api/user/consent`, { headers: authorization });
	const { noticeVersion, researchOrganization } = consentStatus.parse(await consent.json());
	const accepted = await fetch(`${SERVER_URL}/api/user/consent`, {
		method: "PUT",
		headers: { ...authorization, "content-type": "application/json" },
		body: JSON.stringify({
			noticeVersion,
			termsAccepted: true,
			...(researchOrganization === undefined || researchOrganization === null
				? {}
				: { participateInResearch: false, researchOrganization }),
		}),
	});
	if (!accepted.ok) {
		throw new Error(`Accepting the notice failed with ${accepted.status}`);
	}
}

export { expect } from "@playwright/test";
