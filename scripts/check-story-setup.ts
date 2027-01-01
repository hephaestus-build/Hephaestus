import { globSync } from "node:fs";
import path from "node:path";

import { chromium, type Page } from "playwright";

import { asRecord, isRecord, readJsonFileSync } from "./lib/json.ts";
import {
	assertStoryIndex,
	awaitOutcome,
	DEFAULT_SIZE,
	describeFailure,
	lastPhase,
	listenToStorybook,
	storyUrl,
	WATCHED_EVENTS,
	watchDocument,
	type Size,
} from "./story-frames.ts";
import { origin, serve } from "./visual-review.ts";

const integrationsOverview = "domain-integrations-overview--start-here";
const networkStory = "foundations-checks-story-viewport--desktop";
const darkStory = "ui-status-and-progress-toasthost--undo-shows-its-focus-in-dark-mode";
const overlayStory = "patterns-content-and-metadata-infotip--opens-on-hover";
const stories: readonly (readonly [id: string, reason: string, viewport?: Size])[] = [
	[integrationsOverview, "Integration overview links"],
	["patterns-links-and-drawers-pageback--named-parent", "Router ready before play (#5911)"],
	["patterns-links-and-drawers-pageback--history-back", "Router with previous entry"],
	[
		"patterns-links-and-drawers-detaildrawerstack--arrives-with-an-enter-transition",
		"First drawer transition (#6639)",
	],
	[
		"patterns-links-and-drawers-detaildrawerstack--every-level-is-in-front",
		"First drawer top layer (#6639)",
	],
	[darkStory, "Dark theme on a portal"],
	["ui-status-and-progress-toasthost--undo-over-an-open-dialog", "Toast above a dialog"],
	[overlayStory, "Hover opens an overlay"],
	["domain-feedback-practicefeedbackcard--markdown-body", "Markdown loader before play"],
	[networkStory, "Desktop viewport and mock API"],
	[
		"patterns-links-and-drawers-detaildrawerstack--every-level-is-in-front",
		"First drawer in a narrow page (#6639)",
		{ width: 320, height: 568 },
	],
];

async function servesMockAccount(page: Page) {
	return page.evaluate(async () => {
		const response = await fetch("/user", { signal: AbortSignal.timeout(5000) });
		const account: unknown = response.ok ? await response.json() : undefined;
		return (
			typeof account === "object" &&
			account !== null &&
			"username" in account &&
			account.username === "octocat"
		);
	});
}

async function checkPreview(page: Page, id: string, entries: Record<string, unknown>) {
	if (id === integrationsOverview) {
		const links = await page
			.locator("a[href*='?path=']")
			.evaluateAll((anchors) =>
				anchors.map(
					(anchor) =>
						new URL(anchor.getAttribute("href") ?? "", document.baseURI).searchParams.get("path") ??
						"",
				),
			);
		if (links.length === 0) {
			throw new Error("The integration overview has no Storybook links");
		}
		for (const link of new Set(links)) {
			const [, type, target = ""] = link.split("/");
			const entry = entries[target];
			if (!isRecord(entry) || entry.type !== type) {
				throw new Error(`Unknown Storybook destination ${link}`);
			}
		}
	}
	if (id === darkStory && (await page.locator("html.dark").count()) === 0) {
		throw new Error("The document did not receive the dark theme");
	}
	if (id === overlayStory && (await page.evaluate(() => window.__storyPlays?.overlay)) !== true) {
		throw new Error("The document watcher did not see the overlay open");
	}
	if (id === networkStory && !(await servesMockAccount(page))) {
		throw new Error("The preview did not mock GET /user");
	}
}

async function main(directory: string) {
	const entries = asRecord(
		asRecord(readJsonFileSync(path.join(directory, "index.json")), "index.json").entries,
		"Storybook entries",
	);
	for (const [id] of stories) {
		const entry = entries[id];
		if (!isRecord(entry) || entry.type !== "story") {
			throw new Error(`${id}: missing from the built Storybook index`);
		}
	}
	assertStoryIndex(
		{ entries },
		globSync("webapp/src/**/*.stories.{ts,tsx}").map((file) => file.slice("webapp/".length)),
	);

	await using server = await serve(directory);
	const browser = await chromium.launch();
	const failures: Error[] = [];
	try {
		for (const [id, reason, viewport = DEFAULT_SIZE] of stories) {
			console.log(`${id} (${reason})`);
			const page = await browser.newPage({ viewport, locale: "en-US", reducedMotion: "reduce" });
			try {
				await page.addInitScript(listenToStorybook, WATCHED_EVENTS);
				await page.addInitScript(watchDocument);
				const response = await page.goto(storyUrl(origin(server), id), { timeout: 15_000 });
				if (response?.ok() !== true) {
					throw new Error(`The frame returned HTTP ${response?.status() ?? "unknown"}`);
				}
				const { outcome, detail, events } = await awaitOutcome(
					async () => (await page.evaluate(() => window.__storyPlays?.events)) ?? [],
					id,
					30_000,
				);
				if (outcome !== "passed") {
					throw new Error(describeFailure(detail || outcome, lastPhase(events, id), undefined));
				}
				await checkPreview(page, id, entries);
			} catch (error) {
				failures.push(
					new Error(`${id}: ${error instanceof Error ? error.message : String(error)}`),
				);
			} finally {
				await page.close();
			}
		}
	} finally {
		await browser.close();
	}
	if (failures.length > 0) {
		for (const failure of failures) {
			console.error(failure.message);
		}
		process.exitCode = 1;
	}
}

if (import.meta.main) {
	const directory = process.argv[2];
	if (directory === undefined) {
		throw new Error("usage: node scripts/check-story-setup.ts <storybook-static>");
	}
	await main(directory);
}
