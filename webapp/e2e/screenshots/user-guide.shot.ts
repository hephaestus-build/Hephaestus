/**
 * Captures the user-guide screenshots from the built app, in the light and the dark color scheme.
 * The API is the synthetic workspace in `workspace.ts`; a request that it does not answer fails the
 * capture, so a screen never shows an error state that the guide does not describe.
 */
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";

import { type Browser, expect, type Locator, type Page, test } from "@playwright/test";

import { getResponse } from "msw";
import type { WorkspaceMembership } from "@/api/types.gen";
import { THEME_COOKIE } from "@/runtime/theme/theme-cookie";

import { useFixtureApi } from "./fixture-api.ts";
import { BASE_URL } from "./server.ts";
import { settled } from "./settled.ts";
import { NOW, story, WORKSPACE } from "./story.ts";
import { handlers } from "./workspace.ts";

const OUTPUT = path.resolve(import.meta.dirname, "../../../docs/public/img/user");
const API = "http://api.test";
// Narrow enough that the text stays readable when the docs column scales the image down.
const VIEWPORT = { width: 1024, height: 640 };
// WebP of a screen at twice the viewport stays well under this; a larger file is a screen full of noise.
const MAX_BYTES = 150_000;

interface Shot {
	/** The user-guide page that shows the image, and the image's name on it. */
	page: string;
	name: string;
	route: string;
	role: WorkspaceMembership["role"];
	instanceAdmin?: boolean;
	viewport?: typeof VIEWPORT;
	prepare?: (page: Page) => Promise<void>;
	ready: (page: Page) => Locator;
	/** What the image must show when it is below the first screen; the capture scrolls it to the middle of the window. */
	inView?: (page: Page) => Locator;
}

const shots: Shot[] = [
	{
		page: "getting-started",
		name: "ai-choice",
		// Show all three choices and the models, and end above "Get started".
		viewport: { ...VIEWPORT, height: 784 },
		inView: (page) =>
			page.getByRole("radiogroup", {
				name: "Which AI can answer your questions and review your work?",
			}),
		route: `/w/${WORKSPACE}/onboarding`,
		role: "MEMBER",
		ready: (page) => page.getByRole("heading", { name: "Your AI choice" }),
	},
	{
		page: "user-settings",
		name: "ai",
		viewport: { ...VIEWPORT, height: 760 },
		route: `/w/${WORKSPACE}/practices`,
		role: "MEMBER",
		// As a reader gets there. An address that opens the section also marks its entry with a focus ring.
		prepare: async (page) => {
			await page.getByRole("button", { name: story.people.alex.name }).click();
			await page.getByRole("menuitem", { name: "Settings" }).click();
			await page.getByRole("link", { name: "AI", exact: true }).click();
		},
		ready: (page) => page.getByRole("switch", { name: "Comments on your work" }),
	},
	{
		page: "integrations",
		name: "overview",
		route: `/w/${WORKSPACE}/admin/integrations`,
		role: "ADMIN",
		ready: (page) => page.getByRole("heading", { name: "Integrations" }),
	},
	{
		page: "practices",
		name: "setup",
		route: `/w/${WORKSPACE}/admin/practices`,
		role: "ADMIN",
		ready: (page) => page.getByText("Packaging work for review", { exact: true }).first(),
	},
	{
		page: "practices",
		name: "drafts",
		route: `/w/${WORKSPACE}/admin/practices`,
		role: "ADMIN",
		prepare: async (page) => {
			await page.getByRole("button", { name: "Review drafts" }).click();
		},
		ready: (page) => page.getByRole("button", { name: "Review version 1" }),
	},
	{
		page: "practices",
		name: "updates",
		// The comparison table needs room for all three versions and the choice.
		viewport: { width: 1440, height: 900 },
		route: `/w/${WORKSPACE}/admin/practices/releases`,
		role: "ADMIN",
		ready: (page) => page.getByRole("heading", { level: 2, name: "Describe what changed and why" }),
	},
	{
		page: "practice-catalog",
		name: "overview",
		route: "/admin/catalog",
		role: "ADMIN",
		instanceAdmin: true,
		ready: (page) => page.getByText("Packaging work for review", { exact: true }).first(),
	},
	{
		page: "practice-profile",
		name: "overview",
		route: `/w/${WORKSPACE}/practices`,
		role: "MEMBER",
		ready: (page) =>
			page.getByRole("heading", { name: "Reviewers cannot see how to check your change" }),
	},
	{
		page: "ask-hephaestus",
		name: "conversation",
		// Keep the answer above the composer and its jump button.
		viewport: { ...VIEWPORT, height: 820 },
		route: `/w/${WORKSPACE}/conversation`,
		role: "MEMBER",
		ready: (page) => page.getByText("Why did I get feedback about how to verify #223?"),
	},
	{
		page: "practice-feedback-example",
		name: "card",
		route: `/w/${WORKSPACE}/example`,
		role: "MEMBER",
		ready: (page) => page.getByRole("heading", { level: 2, name: "The feedback card" }),
	},
	{
		page: "practice-feedback-example",
		name: "evidence",
		viewport: { ...VIEWPORT, height: 740 },
		route: `/w/${WORKSPACE}/example?view=evidence`,
		role: "MEMBER",
		ready: (page) => page.getByRole("heading", { level: 2, name: /^What the review found/u }),
		// The page tells the reader to read the cited lines, so the image shows them.
		inView: (page) => page.getByRole("figure", { name: /total\.ts/u }).first(),
	},
	{
		page: "practice-feedback-example",
		name: "revision",
		viewport: { ...VIEWPORT, height: 740 },
		route: `/w/${WORKSPACE}/example?view=revision`,
		role: "MEMBER",
		ready: (page) => page.getByRole("heading", { level: 2, name: /^The revised work/u }),
		inView: (page) => page.getByRole("figure", { name: /total\.test\.ts/u }).first(),
	},
	{
		page: "workspace",
		name: "feedback-mode",
		route: `/w/${WORKSPACE}/admin/practices/review`,
		role: "ADMIN",
		ready: (page) => page.getByText("Post on the work", { exact: true }).first(),
		inView: (page) => page.getByText("Post on the work", { exact: true }).first(),
	},
];

async function open(
	browser: Browser,
	shot: Shot,
	colorScheme: "light" | "dark",
	unanswered: Set<string>,
) {
	const context = await browser.newContext({
		baseURL: BASE_URL,
		viewport: shot.viewport ?? VIEWPORT,
		colorScheme,
		reducedMotion: "reduce",
		locale: "en-US",
		timezoneId: "UTC",
	});
	// The reader's theme choice, which the app reads before the first paint.
	await context.addCookies([{ name: THEME_COOKIE, value: colorScheme, url: BASE_URL }]);
	// Nothing outside the app and its fixture API: no avatar or other picture of a real person.
	await context.route(
		(url) => url.origin !== new URL(BASE_URL).origin && url.origin !== API,
		async (route) => route.abort(),
	);
	await useFixtureApi(context, new URL(BASE_URL).origin, API);
	await context.route(`${API}/**`, async (route) => {
		const request = route.request();
		const response = await getResponse(
			handlers(shot.role, shot.instanceAdmin),
			// A screen only reads, so a request carries no body.
			new Request(request.url(), { method: request.method(), headers: request.headers() }),
		);
		if (response === undefined) {
			unanswered.add(`${request.method()} ${new URL(request.url()).pathname}`);
			return route.fulfill({ status: 404 });
		}
		return route.fulfill({
			status: response.status,
			headers: {
				...Object.fromEntries(response.headers),
				// The fixture API is another origin than the app, which the server serves from its own.
				// A cross-origin read sees only the headers a response exposes, and the conversation
				// fails a read without its scope header.
				"access-control-expose-headers": [...response.headers.keys()].join(", "),
			},
			body: Buffer.from(await response.arrayBuffer()),
		});
	});
	const page = await context.newPage();
	await page.clock.setFixedTime(NOW);
	return page;
}

/** Scrolls a screen's subject into the middle of the window, for a subject below the first screen. */
async function scrollToSubject(page: Page, shot: Shot) {
	if (shot.inView !== undefined) {
		// Wait for earlier sections and fonts. A later layout shift would move the subject out of frame.
		await settled(page);
		await shot
			.inView(page)
			.evaluate((element) => element.scrollIntoView({ block: "center", behavior: "instant" }));
	}
}

/** Playwright writes PNG or JPEG only; Chromium's own capture encodes WebP. */
async function captureWebp(page: Page): Promise<Buffer> {
	// A focused field blinks its caret, so two captures of the same screen would differ.
	await page.addStyleTag({ content: "* { caret-color: transparent !important; }" });
	// The clip is in page coordinates, so a screen scrolled to its subject (`inView`) starts there.
	const scroll = await page.evaluate(() => ({ x: window.scrollX, y: window.scrollY }));
	const session = await page.context().newCDPSession(page);
	const { data } = await session.send("Page.captureScreenshot", {
		format: "webp",
		quality: 80,
		// Twice the pixels, so the text stays sharp when the docs column scales the image down.
		clip: { ...scroll, ...(page.viewportSize() ?? VIEWPORT), scale: 2 },
	});
	return Buffer.from(data, "base64");
}

for (const shot of shots) {
	test.describe(`${shot.page}/${shot.name}`, () => {
		for (const colorScheme of ["light", "dark"] as const) {
			test(colorScheme, async ({ browser }) => {
				const unanswered = new Set<string>();
				const page = await open(browser, shot, colorScheme, unanswered);
				await page.goto(shot.route);
				await shot.prepare?.(page);
				await expect(shot.ready(page)).toBeVisible();
				await scrollToSubject(page, shot);
				await settled(page);
				const image = await captureWebp(page);
				// Checked after the capture, so a request made while the screen settled counts too.
				expect([...unanswered], "requests that workspace.ts does not answer").toEqual([]);
				expect(image.byteLength).toBeLessThanOrEqual(MAX_BYTES);

				const file = path.join(OUTPUT, shot.page, `${shot.name}.${colorScheme}.webp`);
				await mkdir(path.dirname(file), { recursive: true });
				await writeFile(file, image);
				await page.context().close();
			});
		}
	});
}
