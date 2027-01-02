/**
 * A workspace admin asks for a new review of a piece of work, opens it, and cancels it, with the
 * keyboard only, in the built app. The overlays nest here: an alert dialog inside a drawer level over
 * the page. Stories prove each level alone (`LiveReview` › `CancelByKeyboard`); this proves what a
 * reader meets across the route: the order Tab reaches the controls in, what is announced, where focus
 * goes after each overlay, and the drawer in both themes with reduced motion, and the review page at 320 CSS pixels.
 *
 * The API is the synthetic workspace of the user-guide screenshots, with the review fixtures of the
 * route tests, so it needs no review runtime.
 */
import { AxeBuilder } from "@axe-core/playwright";
import type { BrowserContext, Locator, Page } from "@playwright/test";
import { getResponse, http, HttpResponse } from "msw";

import type { FeedbackPlan, ReviewAnswers, ReviewDetail } from "@/api/types.gen";
import { reviewDetail, reviewDetailRunning } from "@/areas/reviews/runs/admin/fixtures";
import { reviewHandlers } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import {
	ACROSS_WORKSPACE,
	ACROSS_WORKSPACE_TILES,
} from "@/stories/practices-across-the-workspace-story-data";

import { expect, motionEnded, test } from "./fixtures.ts";
import { tabTo } from "./keyboard.ts";
import { useFixtureApi } from "./screenshots/fixture-api.ts";
import { settled } from "./screenshots/settled.ts";
import { NOW, WORKSPACE } from "./screenshots/story.ts";
import { handlers as workspaceHandlers } from "./screenshots/workspace.ts";
import { E2E_BASE_URL } from "./urls.ts";

const APP = new URL(E2E_BASE_URL).origin;
// On the app's own origin, as the server serves its API: the page's policy allows no other host.
const API = `${APP}/api`;
const EVENTS = "/conversation/events";
const AXE_TAGS = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa", "best-practice"];

const completed = reviewDetail();
const WORK = "Hephaestus#1423";

/**
 * The review side of the server for one ask: the Reviews table shows one finished review of the work
 * until the ask, then the new one too. The new review runs until it is cancelled.
 */
function reviewServer() {
	let asked = false;
	let cancelled = false;
	const requested = (): ReviewDetail => ({
		...reviewDetailRunning,
		item: completed.item,
		...(cancelled && {
			status: "CANCELLED",
			stopReason: "CANCELLED_BY_ADMIN",
			activeJobCount: 0,
			live: { ...reviewDetailRunning.live, status: "CANCELLED", stopReason: "CANCELLED_BY_ADMIN" },
			runs: reviewDetailRunning.runs.map((run) => ({ ...run, state: "canceled", endedAt: NOW })),
		}),
	});
	const ws = `*/workspaces/${WORKSPACE}/practices`;
	return [
		// Read ahead for the sidebar's links: focus that rests on one for 50 ms loads its page.
		http.get(`*/workspaces/${WORKSPACE}/tools`, () => HttpResponse.json([])),
		http.get(`*/workspaces/${WORKSPACE}/people`, () => HttpResponse.json({ content: [] })),
		http.get(`*/workspaces/${WORKSPACE}/work/github/teams`, () => HttpResponse.json([])),
		http.get(`*/workspaces/${WORKSPACE}/work/items`, () => HttpResponse.json({ content: [] })),
		http.get(`${ws}/workspace-overview`, () => HttpResponse.json(ACROSS_WORKSPACE)),
		http.get(`${ws}/tiles`, () => HttpResponse.json(ACROSS_WORKSPACE_TILES)),
		http.get(`${ws}/items/:item/feedback-plan`, () =>
			HttpResponse.json({ n: 0, entries: [], canDecide: false } satisfies FeedbackPlan),
		),
		http.get(`${ws}/reviews`, () => {
			const rows = asked ? [requested(), completed] : [completed];
			return HttpResponse.json({
				content: rows,
				page: 0,
				size: 25,
				totalElements: rows.length,
				totalPages: 1,
			});
		}),
		http.post(`${ws}/review-requests`, () => {
			asked = true;
			return HttpResponse.json({ status: "SUBMITTED", reviewId: reviewDetailRunning.id });
		}),
		http.get(`*/workspaces/${WORKSPACE}/runs/:run/events`, () =>
			HttpResponse.json({ content: [] }),
		),
		http.get(`${ws}/reviews/${reviewDetailRunning.id}`, () => HttpResponse.json(requested())),
		// This review asked no questions, so its page shows no answers.
		http.get(`${ws}/reviews/:review/answers`, () =>
			HttpResponse.json({ criteria: [], findings: [] } satisfies ReviewAnswers),
		),
		http.post(`${ws}/reviews/${reviewDetailRunning.id}/cancel`, () => {
			cancelled = true;
			return HttpResponse.json(requested(), { status: 202 });
		}),
	];
}

/** The built app over the fixture API, as an admin of the synthetic workspace. */
async function serve(context: BrowserContext, unanswered: Set<string>) {
	await context.route(
		(url) => url.origin !== APP,
		async (route) => route.abort(),
	);
	await useFixtureApi(context, APP, API);
	// The flow's own answers first, then the shell of the synthetic workspace, then the review fixtures
	// for every other read of a level: MSW answers with the first match.
	const handlers = [...reviewServer(), ...workspaceHandlers("ADMIN"), ...reviewHandlers()];
	await context.route(`${API}/**`, async (route) => {
		const request = route.request();
		const { pathname } = new URL(request.url());
		if (pathname.endsWith(EVENTS) || /\/runs\/[^/]+\/live$/u.test(pathname)) {
			return route.fulfill({ contentType: "text/event-stream", body: "retry: 3600000\n\n" });
		}
		const response = await getResponse(
			handlers,
			new Request(request.url(), {
				method: request.method(),
				headers: request.headers(),
				body: request.postData(),
			}),
		);
		if (response === undefined) {
			unanswered.add(`${request.method()} ${pathname}`);
			return route.fulfill({ status: 404 });
		}
		return route.fulfill({
			status: response.status,
			headers: Object.fromEntries(response.headers),
			body: Buffer.from(await response.arrayBuffer()),
		});
	});
}

async function axeViolations(page: Page): Promise<string[]> {
	await motionEnded(page);
	// A drawer level and a dialog render in the top layer, outside every landmark by design: each
	// names itself, so `region` has nothing to say about them.
	const { violations } = await new AxeBuilder({ page })
		.withTags(AXE_TAGS)
		.disableRules("region")
		.analyze();
	return violations.flatMap((violation) =>
		violation.nodes.map((node) => `${violation.id}: ${node.target.join(" ")}`),
	);
}

/** How far an element scrolls sideways: more than nothing is content that does not fit. */
async function sideways(locator: Locator): Promise<number> {
	return locator.evaluate((element) => element.scrollWidth - element.clientWidth);
}

/** What slides or scales while it runs: an animation of `transform`, `translate` or `scale`. */
async function movingAnimations(page: Page): Promise<string[]> {
	return page.evaluate(() =>
		document.getAnimations().flatMap((animation) => {
			const { effect } = animation;
			if (!(effect instanceof KeyframeEffect) || animation.playState === "finished") {
				return [];
			}
			const moved = effect
				.getKeyframes()
				.flatMap((frame) => Object.keys(frame))
				.filter((property) => ["transform", "translate", "scale"].includes(property));
			return moved.length === 0 ? [] : [`${effect.target?.nodeName ?? "?"}: ${moved.join(",")}`];
		}),
	);
}

test.use({ reducedMotion: "reduce", colorScheme: "light", timezoneId: "UTC", locale: "en-US" });

test.afterEach(async ({ context }) => context.unrouteAll({ behavior: "ignoreErrors" }));

test("an admin requests a review, opens it and cancels it, keyboard only", async ({
	page,
	context,
}, testInfo) => {
	test.setTimeout(120_000);
	const unanswered = new Set<string>();
	await serve(context, unanswered);
	await page.clock.setFixedTime(NOW);

	await page.goto(`/w/${WORKSPACE}/admin/practices/reviews`);
	await expect(page).toHaveTitle(/· Hephaestus$/u);
	await settled(page);

	await test.step("the row's menu asks, and the row keeps focus while the review runs", async () => {
		const menus = page.getByRole("button", {
			name: new RegExp(`^Actions for review of ${WORK}`, "u"),
		});
		await tabTo(page, menus);
		const asked = await page.locator(":focus").getAttribute("aria-label");
		expect(asked).toMatch(new RegExp(`^Actions for review of ${WORK}`, "u"));
		// The menu opens on Track; Request review is its third action.
		await page.keyboard.press("Enter");
		await page.keyboard.press("ArrowDown");
		await page.keyboard.press("ArrowDown");
		await expect(page.locator(":focus")).toHaveAccessibleName(/^Request review/u);
		await page.keyboard.press("Enter");
		// The new review's row joins the table, and the menu that asked keeps focus.
		await expect(menus).toHaveCount(2);
		await expect(page.locator(":focus")).toHaveAccessibleName(asked ?? "");
		// The ask is now refused while that review runs, and the menu says why.
		await page.keyboard.press("Enter");
		const ask = page.getByRole("menuitem", { name: /^Request review/u });
		await expect(ask).toHaveAttribute("aria-disabled", "true");
		await expect(ask).toHaveAccessibleDescription(
			"A review of this work is already queued or running.",
		);
		await page.keyboard.press("Escape");
	});

	await test.step("the answer is announced, and the way to the new review stays on the page", async () => {
		const notifications = page.getByRole("region", { name: /^Notifications/u });
		await expect(notifications).toContainText("Review requested");
		// UI SDK announces a toast from its own polite live region, outside the list of notifications.
		await expect(page.locator("[aria-live='polite']", { hasText: "Review requested" })).toHaveCount(
			1,
		);
		await expect(page.getByRole("note")).toContainText("Review requested");
	});

	const opener = page.getByRole("link", { name: "View requested review" });
	await test.step("the review opens in a drawer level that takes focus", async () => {
		// The note sits above the table, so the reader goes back to it from the row they pressed.
		await tabTo(page, opener, "Shift+Tab");
		await page.keyboard.press("Enter");
		const level = page.getByRole("dialog").last();
		await expect(level).toBeVisible();
		await expect
			.poll(async () => level.evaluate((element) => element.contains(document.activeElement)))
			.toBe(true);
		expect(await movingAnimations(page), "nothing slides with reduced motion").toEqual([]);
		await settled(page);
	});

	const level = page.getByRole("dialog").last();
	const cancel = level.getByRole("button", { name: "Cancel review" });
	await test.step("the confirmation opens on its safe choice, and Escape closes only it", async () => {
		await tabTo(page, cancel);
		await page.keyboard.press("Enter");
		const confirm = page.getByRole("alertdialog", { name: "Cancel review?" });
		await expect(confirm).toBeVisible();
		await expect(confirm).toHaveAccessibleDescription(
			"Its workflows stop after their current step. Results that they already recorded stay.",
		);
		await expect(confirm.getByRole("button", { name: "Keep running" })).toBeFocused();
		expect(await axeViolations(page)).toEqual([]);

		await page.keyboard.press("Escape");
		await expect(confirm).toBeHidden();
		await expect(level).toBeVisible();
		await expect(cancel).toBeFocused();
	});

	await test.step("a confirmed cancel leaves focus on the action that takes its place", async () => {
		await page.keyboard.press("Enter");
		const confirm = page.getByRole("alertdialog", { name: "Cancel review?" });
		await expect(confirm.getByRole("button", { name: "Keep running" })).toBeFocused();
		await page.keyboard.press("Tab");
		await expect(confirm.getByRole("button", { name: "Cancel review" })).toBeFocused();
		await page.keyboard.press("Enter");
		await expect(confirm).toBeHidden();
		await expect(level.getByRole("button", { name: "Run again", exact: true })).toBeFocused();
	});

	const levelUrl = page.url();
	await test.step("the level passes axe in the light theme", async () => {
		expect(await axeViolations(page)).toEqual([]);
		await testInfo.attach("review level, light", {
			contentType: "image/png",
			body: await page.screenshot(),
		});
	});

	await test.step("Escape closes the level and gives focus back to its link", async () => {
		await page.keyboard.press("Escape");
		await expect(page.getByRole("dialog")).toHaveCount(0);
		await expect(opener).toBeFocused();
	});

	await test.step("the level and the list under it pass axe in the dark theme and fit 320 px", async () => {
		// A direct visit opens the full page. Use the same link to test the drawer over the list.
		await page.emulateMedia({ colorScheme: "dark" });
		await expect(page.locator("html")).toHaveClass(/dark/u);
		await expect(opener).toBeFocused();
		await page.keyboard.press("Enter");
		await expect(page).toHaveURL(levelUrl);
		await expect(level).toBeVisible();
		await settled(page);
		expect(await axeViolations(page)).toEqual([]);
		await testInfo.attach("review level, dark", {
			contentType: "image/png",
			body: await page.screenshot(),
		});
		await expect
			.poll(async () => sideways(level.locator('[data-slot="drawer-body"]')), "the level's body")
			.toBe(0);
		await expect
			.poll(async () =>
				level.evaluate((element) => element.getBoundingClientRect().right <= window.innerWidth),
			)
			.toBe(true);
		// At phone width the router replaces the drawer with the same review on its own page.
		await page.setViewportSize({ width: 320, height: 640 });
		await expect(page.getByRole("dialog")).toHaveCount(0);
		const reviewPage = page.locator('[data-slot="page"]').filter({
			has: page.getByRole("heading", { name: "Review", level: 1, exact: true }),
		});
		await expect(reviewPage.getByRole("button", { name: "Run again", exact: true })).toBeVisible();
		await expect(page).toHaveURL(levelUrl);
		await expect.poll(async () => sideways(page.locator("html")), "the page").toBe(0);
		await expect.poll(async () => sideways(reviewPage), "the review at 320 px").toBe(0);
		await expect
			.poll(async () =>
				reviewPage.evaluate(
					(element) => element.getBoundingClientRect().right <= window.innerWidth,
				),
			)
			.toBe(true);
		expect(await axeViolations(page)).toEqual([]);
		await testInfo.attach("review page, 320 px, dark", {
			contentType: "image/png",
			body: await page.screenshot(),
		});
		// A direct visit has no in-app history. Its Back link names the parent list.
		await page.goto(`/w/${WORKSPACE}/admin/practices/reviews`);
		await page.goto(levelUrl);
		await expect(
			page.getByRole("heading", { name: "Review", level: 1, exact: true }),
		).toBeVisible();
		await expect(page.getByRole("link", { name: "Back to Reviews" })).toBeVisible();
		await expect(page.getByRole("button", { name: "Run again", exact: true })).toBeVisible();
		await expect(page.getByRole("dialog")).toHaveCount(0);
		// Check the list itself at the same width.
		await page.goto(`/w/${WORKSPACE}/admin/practices/reviews`);
		await settled(page);
		expect(await axeViolations(page)).toEqual([]);
	});

	expect([...unanswered], "requests the fixture API does not answer").toEqual([]);
});
