/**
 * Get started and the example of feedback in the built app, against the synthetic workspace of the
 * user-guide screenshots: a member whose first review still waits for their own work. It proves the
 * routed path at 320 px (the line in the page flow, focus, Back to the opener, the boundary between
 * the example and the member's real state) and the sidebar popover on a wide window. Every state it
 * reaches is attached as a screenshot.
 */
import type { BrowserContext, Page } from "@playwright/test";

import { getResponse, http, HttpResponse } from "msw";

import { expect, test } from "./fixtures.ts";
import { API, APP } from "./journey-cost.ts";
import { useFixtureApi } from "./screenshots/fixture-api.ts";
import { NOW, WORKSPACE } from "./screenshots/story.ts";
import { handlers, onboarding } from "./screenshots/workspace.ts";

const GET_STARTED_PAGE = `/w/${WORKSPACE}/onboarding`;
const PROFILE = `/w/${WORKSPACE}/practices?view=yours`;

/**
 * The member before their first review: no review recorded, nothing that blocks one, and so no
 * standing and no feedback yet.
 */
const dayOne = [
	http.get(`*/workspaces/${WORKSPACE}/onboarding/me`, () =>
		HttpResponse.json({ ...onboarding, getStartedHidden: false }),
	),
	http.get(`*/workspaces/${WORKSPACE}/practice-profile/overview`, () =>
		HttpResponse.json({
			latestReview: null,
			activeReview: null,
			finishedWithoutObservations: null,
			reviewReadiness: {
				blocker: null,
				events: ["scm.pull_request.opened"],
			},
			reviewedItems: [],
			changes: [],
			window: { since: NOW.toISOString(), until: NOW.toISOString() },
		}),
	),
	http.get(`*/workspaces/${WORKSPACE}/practices/standings`, () => HttpResponse.json([])),
	http.get(`*/workspaces/${WORKSPACE}/practice-groups/standings`, () => HttpResponse.json([])),
	http.get(`*/workspaces/${WORKSPACE}/practices/reviewed`, () => HttpResponse.json([])),
	http.get(`*/workspaces/${WORKSPACE}/practices/feedback/practice-page`, () =>
		HttpResponse.json([]),
	),
];

/** Answers the API from the synthetic workspace and records every request the page makes. */
async function member(context: BrowserContext): Promise<string[]> {
	const requests: string[] = [];
	await context.route(
		(url) => url.origin !== APP,
		async (route) => route.abort(),
	);
	await useFixtureApi(context, APP, API);
	await context.route(`${API}/**`, async (route) => {
		const request = route.request();
		requests.push(`${request.method()} ${new URL(request.url()).pathname}`);
		const response = await getResponse(
			[...dayOne, ...handlers("MEMBER")],
			new Request(request.url(), { method: request.method(), headers: request.headers() }),
		);
		if (response === undefined) {
			return route.fulfill({ status: 404 });
		}
		return route.fulfill({
			status: response.status,
			headers: Object.fromEntries(response.headers),
			body: Buffer.from(await response.arrayBuffer()),
		});
	});
	return requests;
}

async function shot(page: Page, name: string) {
	await test.info().attach(name, { body: await page.screenshot(), contentType: "image/png" });
}

/**
 * Tabs through every control of the page from its top and returns the ones that, once focused, lie
 * under the Get started button (WCAG 2.4.11). A control is sampled at its centre and four corners.
 */
async function focusedControlsUnderEntry(page: Page): Promise<string[]> {
	await page.evaluate(() => window.scrollTo(0, 0));
	await page.locator("body").focus();
	const covered: string[] = [];
	for (let step = 0; step < 300; step += 1) {
		await page.keyboard.press("Tab");
		const hit = await page.evaluate(() => {
			const active = document.activeElement;
			if (!(active instanceof HTMLElement) || active === document.body) {
				return { done: false, covered: null };
			}
			if (active.dataset.walked === "yes") {
				return { done: true, covered: null };
			}
			active.dataset.walked = "yes";
			const entry = [...document.querySelectorAll("button")].find(
				(each) => each.getAttribute("aria-label")?.startsWith("Get started") === true,
			);
			if (entry === undefined || entry.contains(active)) {
				return { done: false, covered: null };
			}
			const box = active.getBoundingClientRect();
			const points = [
				[0.5, 0.5],
				[0.1, 0.1],
				[0.9, 0.1],
				[0.1, 0.9],
				[0.9, 0.9],
			].map(([x = 0, y = 0]) => [box.left + box.width * x, box.top + box.height * y] as const);
			const under = points.some(([x, y]) => {
				const top = document.elementFromPoint(x, y);
				return top !== null && entry.contains(top);
			});
			return { done: false, covered: under ? active.textContent.trim().slice(0, 60) : null };
		});
		if (hit.done) {
			break;
		}
		if (hit.covered !== null) {
			covered.push(hit.covered);
		}
	}
	return covered;
}

test.afterEach(async ({ context }) => context.unrouteAll({ behavior: "ignoreErrors" }));

test("at 320 px Get started is a line in the page, and the example keeps to its own page", async ({
	page,
	context,
}) => {
	await page.setViewportSize({ width: 320, height: 640 });
	const requests = await member(context);
	await page.clock.setFixedTime(NOW);

	await page.goto(PROFILE);
	const entry = page.getByRole("link", { name: /^Get started 1 of 2 done/u });
	await expect(entry).toBeVisible();
	// Nothing floats: no sidebar button on a narrow window.
	await expect(page.getByRole("button", { name: /^Get started/u })).toHaveCount(0);
	await shot(page, "320-profile-entry");

	// The member's own page read its feed; from here on, nothing may.
	const before = requests.length;
	await entry.focus();
	await page.keyboard.press("Enter");
	await expect(page).toHaveURL(new RegExp(`${GET_STARTED_PAGE}#get-started$`, "u"));
	const section = page.getByRole("region", { name: "Get started" });
	// The address named the section: it comes into view with focus on its heading.
	const sectionHeading = section.getByRole("heading", { level: 2, name: "Get started" });
	await expect(sectionHeading).toBeFocused();
	await expect(sectionHeading).toBeInViewport();
	await expect(page.getByText("Current choice: In-house", { exact: true })).toBeVisible();
	await shot(page, "320-get-started-page");

	const example = section.getByRole("link", { name: "Follow an example of feedback" });
	await example.focus();
	await page.keyboard.press("Enter");
	await expect(page).toHaveURL(new RegExp(`/w/${WORKSPACE}/example`, "u"));
	const label = page.getByRole("region", { name: "This is an example, not your work" });
	await expect(label).toBeVisible();
	// Get started itself stays off the example, so the label is the first thing on the page.
	await expect(page.getByRole("link", { name: /^Get started/u })).toHaveCount(0);
	await test.info().attach("320-example-aria", {
		body: await page.locator("main").ariaSnapshot(),
		contentType: "text/plain",
	});
	await shot(page, "320-example-card");

	await page.getByRole("link", { name: /^Next: What the review found/u }).focus();
	await page.keyboard.press("Enter");
	const found = page.getByRole("heading", { level: 2, name: /^What the review found on #34/u });
	await expect(found).toBeFocused();
	await expect(label).toBeVisible();
	await shot(page, "320-example-evidence");

	// Back steps through the example, then out of it to the page that opened it.
	await page.goBack();
	await expect(page.getByRole("heading", { level: 2, name: "The feedback card" })).toBeVisible();
	await page.goBack();
	await expect(page).toHaveURL(new RegExp(GET_STARTED_PAGE, "u"));
	await expect(page.getByRole("region", { name: "Get started" })).toBeVisible();
	await shot(page, "320-back-at-opener");

	const after = requests.slice(before);
	expect(after.filter((request) => request.includes("/practices/feedback"))).toEqual([]);
	expect(after.filter((request) => !request.startsWith("GET "))).toEqual([]);
});

test("on a wide window the sidebar button opens the list, covers nothing, and Escape gives focus back", async ({
	page,
	context,
}) => {
	await page.setViewportSize({ width: 1280, height: 800 });
	await member(context);
	await page.clock.setFixedTime(NOW);

	await page.goto(PROFILE);
	const button = page.getByRole("button", { name: "Get started 1 of 2 done" });
	// The button sits in the sidebar's footer, its own column: in view at the page's top and end.
	await page.evaluate(() => window.scrollTo(0, 0));
	await expect(button).toBeInViewport({ ratio: 1 });
	await shot(page, "wide-sidebar-top");
	await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
	await expect(button).toBeInViewport({ ratio: 1 });
	await shot(page, "wide-sidebar-end");
	await expect(page.getByRole("dialog", { name: "Get started" })).toHaveCount(0);
	await button.focus();
	await page.keyboard.press("Enter");
	const list = page.getByRole("dialog", { name: "Get started" });
	await expect(list).toBeVisible();
	await expect(list.getByText("You chose In-house.", { exact: true })).toBeVisible();
	await expect(list).toBeInViewport({ ratio: 1 });
	await expect(button).toBeInViewport({ ratio: 1 });
	await expect(
		list.getByRole("link", { name: "Continue: Follow an example of feedback" }),
	).toBeVisible();
	await test
		.info()
		.attach("wide-popover-aria", { body: await list.ariaSnapshot(), contentType: "text/plain" });
	await shot(page, "wide-popover");
	await page.keyboard.press("Escape");
	await expect(list).toBeHidden();
	await expect(button).toBeFocused();

	// Focus never lands under the button: every control that Tab reaches on the page is free of it
	// (WCAG 2.4.11).
	expect(await focusedControlsUnderEntry(page)).toEqual([]);

	// A level opened by the page's own control slides over the page; the button stays where it was.
	const before = await button.boundingBox();
	await page.getByRole("link", { name: "See all practice groups" }).click();
	await expect(page.getByRole("dialog", { name: /practice groups/iu })).toBeVisible();
	await page.waitForFunction(() => document.getAnimations().length === 0);
	expect(await button.boundingBox()).toStrictEqual(before);
	await shot(page, "wide-level-open");
});
