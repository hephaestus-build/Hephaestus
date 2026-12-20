import { createHash, randomUUID } from "node:crypto";

import { AxeBuilder } from "@axe-core/playwright";
import type { Locator, Page } from "@playwright/test";
import { z } from "zod";

import { expect, test as base } from "./fixtures";
import { asFirstVisit, asReturningReader } from "./screenshots/first-visit.ts";
import { settled } from "./screenshots/settled.ts";
import { E2E_API_URL } from "./urls.ts";

/**
 * The integrated half of the accessibility evaluation in
 * `docs/contributor/accessibility-audit-plan.mdx`: the built SPA against the real server, which no
 * story can see. A story proves a component in isolation; this proves what a person meets — the
 * title of each page, the landmarks around it, the order Tab walks it in, what a narrow or
 * magnified window does to it, and what a menu or dialog does with focus.
 *
 * It decides nothing a screen reader decides. NVDA and VoiceOver are run by a person, and the
 * dated record in `docs/contributor/` says which of them has been.
 */

interface Surface {
	name: string;
	/** The address, or how to make one for a page that opens something short-lived. */
	path: string | (() => Promise<string>);
	/** The page that says so when nothing is at the address. Every other surface must be a page that exists. */
	missing?: boolean;
}

const PUBLIC: Surface[] = [
	{ name: "Landing", path: "/" },
	{ name: "Worked example", path: "/example" },
	{ name: "About", path: "/about" },
	{ name: "Imprint", path: "/imprint" },
	{ name: "Privacy", path: "/privacy" },
	{ name: "Sign in", path: "/login" },
	{ name: "Workspace sign in", path: "/w/e2e/login" },
	{ name: "Public workspace activity", path: "/w/e2e-public?range=all" },
	{ name: "Sign-in problem", path: "/auth/error" },
	{ name: "Unsubscribe", path: "/unsubscribe" },
	{ name: "Not found", path: "/no-such-page", missing: true },
];

const SIGNED_IN: Surface[] = [
	{ name: "New workspace", path: "/workspaces/new" },
	{ name: "New GitHub workspace", path: "/workspaces/new/github" },
	{ name: "New GitLab workspace", path: "/workspaces/new/gitlab" },
	{ name: "Integration callback", path: "/integrations" },
	{ name: "Settings", path: "/settings" },
	{ name: "Practice profile", path: "/w/e2e/practice-profile" },
	{ name: "Activity", path: "/w/e2e/activity" },
	{ name: "Workspace activity", path: "/w/e2e/workspace-activity" },
	{ name: "Practices across the workspace", path: "/w/e2e/practices-across-the-workspace" },
	{ name: "Teams", path: "/w/e2e/teams" },
	{
		name: "Project reviews",
		path: "/w/e2e/team-projects/e2e0c0a0-0000-4000-8000-000000000010/reviews",
	},
	{ name: "Join a team project", path: "/join/e2e#e2e-fixture-join-link-not-a-secret-00000000" },
	{ name: "Connect an editor", path: pairingPath },
	{ name: "Ask Hephaestus", path: "/w/e2e/conversation" },
	{ name: "Onboarding", path: "/w/e2e/onboarding" },
	{ name: "Members", path: "/w/e2e/admin/members" },
	{ name: "Teams admin", path: "/w/e2e/admin/teams" },
	{ name: "Team projects", path: "/w/e2e/admin/team-projects" },
	{ name: "Practices", path: "/w/e2e/admin/practices" },
	{ name: "Catalog updates", path: "/w/e2e/admin/practices/releases" },
	{ name: "Review settings", path: "/w/e2e/admin/practices/review" },
	{ name: "Practice reviews", path: "/w/e2e/admin/practices/reviews" },
	{ name: "Review overview", path: "/w/e2e/admin/practices/reviews/overview" },
	{ name: "Review problems", path: "/w/e2e/admin/practices/reviews/problems" },
	{ name: "Review results", path: "/w/e2e/admin/practices/reviews/results" },
	{ name: "Review feedback", path: "/w/e2e/admin/practices/reviews/feedback" },
	{ name: "Scans", path: "/w/e2e/admin/practices/scans" },
	{ name: "AI models", path: "/w/e2e/admin/models" },
	{ name: "AI usage", path: "/w/e2e/admin/usage" },
	{ name: "Integrations", path: "/w/e2e/admin/integrations" },
	{ name: "Source control", path: "/w/e2e/admin/integrations/scm" },
	{ name: "Outline", path: "/w/e2e/admin/integrations/outline" },
	{ name: "Slack", path: "/w/e2e/admin/integrations/slack" },
	{ name: "Workspace settings", path: "/w/e2e/admin/settings" },
	{ name: "Audit log", path: "/w/e2e/admin/audit" },
	{ name: "Instance overview", path: "/admin" },
	{ name: "Instance users", path: "/admin/users" },
	{ name: "Instance workspaces", path: "/admin/workspaces" },
	{ name: "Instance audit log", path: "/admin/audit" },
	{ name: "Practice catalog", path: "/admin/catalog" },
	{ name: "Instance AI models", path: "/admin/models" },
	{ name: "Instance AI usage", path: "/admin/usage" },
	{ name: "Instance settings", path: "/admin/settings" },
	{ name: "Login providers", path: "/admin/login-providers" },
	{ name: "Product feedback", path: "/admin/feedback" },
	{ name: "Person data", path: "/admin/person-data" },
];

// More stops than any page has, so a page Tab cannot leave is told from a long one.
const MAX_TAB_STOPS = 400;

// Every page names itself ahead of the product; the fallback is the product's name alone.
const PAGE_TITLE = /^.+ · Hephaestus$/u;

// An address that leads nowhere shows a page with a title of its own, which passes every other check here.
const MISSING_PAGE = "We could not find this page";

const AXE_TAGS = ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa", "best-practice"];

// 400% zoom of a 1280px window is 320 CSS px wide and 200% is 640 (WCAG 2.2 SC 1.4.4 and 1.4.10).
const NARROW_WIDTHS = [320, 640];

// The theme follows the system, so the scheme is pinned: a machine set to dark would otherwise
// have the "light" scan measure the dark theme twice.
const publicTest = base.extend({
	colorScheme: "light",
	storageState: { cookies: [], origins: [] },
});

const signedInTest = base.extend({
	colorScheme: "light",
	storageState: async ({ adminSession }, use) => use(adminSession),
	// A returning reader, who hid Get started, so a scan or a Tab walk meets the page itself.
	context: async ({ context }, use) => {
		await asReturningReader(context);
		await use(context);
	},
});
/** A reader on their first visit, with no Get started record in this browser. */
const firstVisitTest = base.extend({
	colorScheme: "light",
	storageState: async ({ adminSession }, use) => use(adminSession),
	context: async ({ context }, use) => {
		await asFirstVisit(context);
		await use(context);
	},
});

/**
 * A pairing request lives five minutes, so the page gets a new one from the endpoint that the Figma plugin calls. The
 * endpoint refuses a session cookie, so the call does not go through the signed-in browser context.
 */
async function pairingPath(): Promise<string> {
	const response = await fetch(`${E2E_API_URL}/host/pairings`, {
		method: "POST",
		headers: { "Content-Type": "application/json" },
		body: JSON.stringify({
			clientKind: "FIGMA_PLUGIN",
			deviceLabel: "Figma, accessibility check",
			codeChallenge: createHash("sha256").update(randomUUID()).digest("base64url"),
			codeChallengeMethod: "S256",
		}),
	});
	expect(response.status).toBe(201);
	const { pairingId } = z.object({ pairingId: z.uuid() }).parse(await response.json());
	return `/pair?request=${pairingId}`;
}

async function open(page: Page, path: string) {
	await page.goto(path);
	await loaded(page);
}

async function openSurface(page: Page, { path }: Surface) {
	await open(page, typeof path === "string" ? path : await path());
}

async function expectAddressExists(page: Page, { missing = false }: Surface) {
	await expect(page.getByRole("heading", { name: MISSING_PAGE })).toHaveCount(missing ? 1 : 0);
}

/**
 * The router sets a page's own title once its route has loaded; a page whose scripts failed to load
 * never gets one. Then the page shows its data. The test's own timeout bounds the waits, so a busy
 * server only slows them down.
 */
async function loaded(page: Page) {
	await expect(page, "the page loads its route").toHaveTitle(PAGE_TITLE, { timeout: 0 });
	await settled(page);
}

/** What a reader whose system is set to dark gets: the theme follows the system. */
async function reloadInDarkScheme(page: Page) {
	await page.emulateMedia({ colorScheme: "dark" });
	await page.reload();
	await loaded(page);
	await expect(page.locator("html")).toHaveClass(/dark/u);
}

/** What axe reports on the page as it is now, one line per node. */
async function axeViolations(page: Page, { overlay = false } = {}): Promise<string[]> {
	const builder = new AxeBuilder({ page }).withTags(AXE_TAGS);
	// A menu or dialog is portalled to the end of the body, outside every landmark by design: the
	// widget names itself, so `region` has nothing to say about it.
	const { violations } = await (overlay ? builder.disableRules("region") : builder).analyze();
	return violations.flatMap((violation) =>
		violation.nodes.map((node) => `${violation.id}: ${node.target.join(" ")}`),
	);
}

async function expectNoNarrowOverflow(page: Page) {
	for (const width of NARROW_WIDTHS) {
		await page.setViewportSize({ width, height: 256 });
		// Media-query subscribers can render after the viewport change returns.
		await expect
			.poll(
				async () =>
					page.evaluate(
						() => document.documentElement.scrollWidth - document.documentElement.clientWidth,
					),
				{ message: `scrolls sideways at ${width}px` },
			)
			.toBeLessThanOrEqual(0);
	}
}

/**
 * Motion that starts by itself, never ends and is not a progress indicator needs a way to stop it
 * (SC 2.2.2). Everything decorative here plays once; what loops is a spinner or a skeleton.
 */
async function loopingAnimations(page: Page): Promise<string[]> {
	return page.evaluate(() =>
		document
			.getAnimations()
			.filter((animation) => animation.effect?.getComputedTiming().iterations === Infinity)
			.flatMap((animation) => {
				const target = animation.effect instanceof KeyframeEffect ? animation.effect.target : null;
				const progress = target?.closest(
					'[data-slot="spinner"], [data-slot="skeleton"], [aria-busy="true"], [role="progressbar"], .animate-spin, .animate-pulse',
				);
				return progress || !target
					? []
					: [`${target.tagName.toLowerCase()} ${target.getAttribute("class") ?? ""}`];
			}),
	);
}

for (const [group, test, surfaces] of [
	["public", publicTest, PUBLIC],
	["signed in", signedInTest, SIGNED_IN],
] as const) {
	test.describe(`${group} surfaces`, () => {
		for (const surface of surfaces) {
			test(surface.name, async ({ page }) => {
				// A Tab walk, two scans and two reflow widths: more than the suite's default minute when
				// the server is busy.
				test.setTimeout(120_000);
				await openSurface(page, surface);

				await test.step("the address leads to its page", async () => {
					await expectAddressExists(page, surface);
				});
				await test.step("the page has a title of its own", async () => {
					await expect(page).toHaveTitle(PAGE_TITLE);
				});
				await test.step("nothing loops with no way to stop it", async () => {
					expect(await loopingAnimations(page)).toEqual([]);
				});
				await test.step("Tab shows where it is and can leave", async () => {
					const walk = await walkTabOrder(page);
					expect(walk.problems).toEqual([]);
					expect(walk.leftDocument).toBe(true);
				});
				await test.step("axe, light", async () => {
					expect(await axeViolations(page)).toEqual([]);
				});
				await test.step("axe, dark", async () => {
					await reloadInDarkScheme(page);
					expect(await axeViolations(page)).toEqual([]);
				});
				await test.step("no sideways scrolling at 320 and 640 CSS pixels", async () => {
					await expectNoNarrowOverflow(page);
				});
			});
		}
	});
}

/**
 * A scroll that names no behaviour, or names `auto`, takes the root's `scroll-behavior` (CSSOM View).
 * The root glides only for a reader who has not asked for reduced motion, so every such scroll in
 * the app jumps for one who has (SC 2.3.3).
 */
for (const [reducedMotion, rootBehavior] of [
	["reduce", "auto"],
	["no-preference", "smooth"],
] as const) {
	publicTest.describe(`with reduced motion "${reducedMotion}"`, () => {
		publicTest.use({ reducedMotion });

		publicTest(`the page scrolls with "${rootBehavior}" behaviour`, async ({ page }) => {
			await open(page, "/");
			const behavior = await page.evaluate(
				() => getComputedStyle(document.documentElement).scrollBehavior,
			);
			expect(behavior).toBe(rootBehavior);
		});
	});
}

interface FocusStop {
	label: string;
	/** Name and position together, so the same control twice in a row is told from two like it. */
	at: string;
	problem?: string;
}

const COVERED = "covered by another element";

async function inspectFocus(page: Page) {
	return page.evaluate((covered): FocusStop | null => {
		const element = document.activeElement;
		if (!element || element === document.body) {
			return null;
		}
		const box = element.getBoundingClientRect();
		const style = getComputedStyle(element);
		const indicated =
			(style.outlineStyle !== "none" && Number.parseFloat(style.outlineWidth) > 0) ||
			style.boxShadow !== "none";
		// Level AA asks only that the control is not entirely hidden, so one of five sample points
		// reaching it is enough.
		const obscured = [
			[0.5, 0.5],
			[0.1, 0.1],
			[0.9, 0.1],
			[0.1, 0.9],
			[0.9, 0.9],
		].every(([x = 0, y = 0]) => {
			const hit = document.elementFromPoint(box.left + box.width * x, box.top + box.height * y);
			return !hit || !(element.contains(hit) || hit.contains(element));
		});
		const name = element.getAttribute("aria-label") ?? element.textContent;
		const label = `${element.tagName.toLowerCase()} "${name.trim().slice(0, 40)}"`;
		const at = `${label} ${box.top}|${box.left}`;
		if (!indicated) {
			return { label, at, problem: "no focus indicator" };
		}
		return obscured ? { label, at, problem: covered } : { label, at };
	}, COVERED);
}

/**
 * Walks Tab from the top of the page until it leaves the document or comes back to the skip link,
 * which is where the browsers differ, and reports each stop that shows no focus indicator (SC 2.4.7)
 * or that something else sits on top of (SC 2.4.11).
 */
async function walkTabOrder(page: Page) {
	const problems: string[] = [];
	let leftDocument = false;
	let firstStop: string | undefined;
	let previousStop: string | undefined;
	// `scroll-smooth` is on the root, and a focused control is still moving while it scrolls.
	await page.addStyleTag({ content: "html { scroll-behavior: auto !important; }" });
	for (let step = 0; step < MAX_TAB_STOPS; step += 1) {
		await page.keyboard.press("Tab");
		let stop = await inspectFocus(page);
		if (stop?.problem === COVERED) {
			// WebKit scrolls a control inside a scrolling list into view a frame after focusing it, so
			// only a control that stays covered is a finding.
			await expect(async () => {
				stop = await inspectFocus(page);
				expect(stop?.problem).not.toBe(COVERED);
			})
				.toPass({ timeout: 1000 })
				.catch(() => undefined);
		}
		// Chromium hands focus to the browser's own controls after the last stop, Firefox wraps to the
		// first, and headless Firefox stays on the last: any of the three is Tab leaving the page.
		if (!stop || stop.label === firstStop || stop.at === previousStop) {
			leftDocument = true;
			break;
		}
		firstStop ??= stop.label;
		previousStop = stop.at;
		if (stop.problem !== undefined) {
			problems.push(`${stop.label}: ${stop.problem}`);
		}
	}
	// Firefox leaves focus on the last stop, and a tooltip on it is still fading in when axe measures.
	await page.evaluate(() => {
		if (document.activeElement instanceof HTMLElement) {
			document.activeElement.blur();
		}
	});
	// UI SDK keeps a closed tooltip in the page with `hidden`; one without it is still showing or fading.
	await expect(page.locator('[data-slot="tooltip-content"]:not([hidden])')).toHaveCount(0);
	return { problems, leftDocument };
}

base.describe("keyboard", () => {
	publicTest("the skip link is the first stop and moves focus to the page", async ({ page }) => {
		await open(page, "/about");
		await page.keyboard.press("Tab");
		const skip = page.getByRole("link", { name: "Skip to main content" });
		await expect(skip).toBeFocused();
		await expect(skip).toBeInViewport();

		await page.keyboard.press("Enter");
		await expect(page.getByRole("main")).toBeFocused();
	});

	signedInTest(
		"a menu takes focus, passes axe, and gives focus back on Escape",
		async ({ page }) => {
			await open(page, "/w/e2e/admin/practices");
			const account = page.getByRole("button", { name: /^Account/u });
			await account.focus();
			await page.keyboard.press("Enter");

			const menu = page.getByRole("menu");
			await expect(menu.getByRole("menuitem", { name: "User settings" })).toBeVisible();
			await expect(menu).toContainText("Sign out");
			expect(await axeViolations(page, { overlay: true })).toEqual([]);

			await page.keyboard.press("Escape");
			await expect(menu).toBeHidden();
			await expect(account).toBeFocused();
		},
	);

	signedInTest(
		"a dialog takes focus, passes axe, and gives focus back on Escape",
		async ({ page }) => {
			await open(page, "/w/e2e/admin/practices");
			const trigger = page.getByRole("button", { name: "Create group" });
			await trigger.focus();
			await page.keyboard.press("Enter");

			const dialog = page.getByRole("dialog", { name: "Create group" });
			await expect(dialog).toBeVisible();
			await expect(dialog.getByRole("textbox", { name: "Name" })).toBeFocused();
			expect(await axeViolations(page, { overlay: true })).toEqual([]);

			await page.keyboard.press("Escape");
			await expect(dialog).toBeHidden();
			await expect(trigger).toBeFocused();
		},
	);

	firstVisitTest(
		"a first visit opens nothing by itself, and the example of feedback passes axe and works by keyboard",
		async ({ page }) => {
			await open(page, "/w/e2e/practice-profile");
			await expect(page.getByRole("dialog", { name: "Get started" })).toHaveCount(0);

			await open(page, "/w/e2e/example");
			await expect(
				page.getByRole("region", { name: "This is an example, not your work" }),
			).toBeVisible();
			expect(await axeViolations(page)).toEqual([]);
			await page.getByRole("link", { name: /^Next: What the review found/u }).focus();
			await page.keyboard.press("Enter");
			await expect(
				page.getByRole("heading", { level: 2, name: /^What the review found on #34/u }),
			).toBeFocused();
			expect(await axeViolations(page)).toEqual([]);
		},
	);

	signedInTest(
		"collapsed to icons, the sidebar still names each link and its tooltip can be dismissed",
		async ({ page }) => {
			await open(page, "/w/e2e/admin/members");
			await page.getByRole("banner").getByRole("button", { name: "Toggle sidebar" }).click();
			// The header slides under the pointer as the sidebar narrows and would open its tooltip.
			await page.mouse.move(640, 600);
			await expect(page.locator('[data-slot="tooltip-content"]:not([hidden])')).toHaveCount(0);
			// The group labels fade out, and contrast measured mid-fade is the fade's.
			await page.waitForFunction(() => document.getAnimations().length === 0);
			expect(await axeViolations(page)).toEqual([]);

			const link = page
				.getByRole("navigation", { name: "Primary" })
				.getByRole("link", { name: "Activity", exact: true });
			// Arrived at by key, since a tooltip opens for the keyboard and not for a script's focus().
			await link.focus();
			await page.keyboard.press("Shift+Tab");
			await page.keyboard.press("Tab");
			await expect(link).toBeFocused();
			// Focus alone shows it, the pointer may rest on it, and Escape dismisses it without moving
			// focus (SC 1.4.13).
			const tooltip = page.locator('[data-slot="tooltip-content"][data-open]', {
				hasText: /^Activity$/u,
			});
			await expect(tooltip).toHaveText("Activity");
			await tooltip.hover();
			await expect(tooltip).toBeVisible();
			await page.keyboard.press("Escape");
			await expect(tooltip).toBeHidden();
			await expect(link).toBeFocused();
		},
	);

	signedInTest("following a link tells a screen reader the page it reached", async ({ page }) => {
		await open(page, "/w/e2e/admin/members");
		const announcer = page.locator('[data-slot="route-announcer"]');
		await expect(announcer).toHaveText("");

		await page
			.getByRole("navigation", { name: "Primary" })
			.getByRole("link", { name: "AI usage" })
			.click();
		await expect(announcer).toHaveText("AI usage · Admin · Hephaestus");

		// A change of search is the same page, so there is nothing new to say.
		await page.getByRole("link", { name: "Previous month" }).click();
		await expect(page).toHaveURL(/month=/u);
		await expect(announcer).toHaveText("AI usage · Admin · Hephaestus");
	});
});

/**
 * Presses Tab until the control has focus, the way a person without a pointer reaches it. A control that already has
 * focus, such as the field a panel opens on, needs no press: without a focus trap, a press would leave it for the page.
 */
async function tabTo(page: Page, target: Locator) {
	for (let step = 0; step < 40; step += 1) {
		if (await target.evaluate((element) => element === document.activeElement)) {
			return;
		}
		await page.keyboard.press("Tab");
	}
	throw new Error("Tab never reached the control");
}

base.describe("complete processes, keyboard only", () => {
	publicTest("a new person signs in and accepts the terms", async ({ page }) => {
		await open(page, "/login");
		await tabTo(page, page.getByPlaceholder("username"));
		await page.keyboard.type(`a11y-${randomUUID().slice(0, 8)}`);
		await page.keyboard.press("Enter");

		await expect(page).toHaveTitle("Terms and consent · Hephaestus");
		const terms = page.getByRole("checkbox", { name: /terms/iu });
		await tabTo(page, terms);
		await expect(page.getByRole("button", { name: "Save and continue" })).toBeDisabled();
		await page.keyboard.press("Space");
		await expect(terms).toBeChecked();

		await tabTo(page, page.getByRole("button", { name: "Save and continue" }));
		await page.keyboard.press("Enter");
		await expect(page).not.toHaveTitle("Terms and consent · Hephaestus");
		expect(await axeViolations(page)).toEqual([]);
	});

	signedInTest("a practice group is created, shown and deleted", async ({ page }) => {
		const name = `Keyboard ${randomUUID().slice(0, 8)}`;
		await open(page, "/w/e2e/admin/practices");

		await page.getByRole("button", { name: "Create group" }).focus();
		await page.keyboard.press("Enter");
		const dialog = page.getByRole("dialog", { name: "Create group" });
		await expect(dialog.getByRole("textbox", { name: "Name" })).toBeFocused();
		await page.keyboard.type(name);
		await tabTo(page, dialog.getByRole("button", { name: "Create group", exact: true }));
		await page.keyboard.press("Enter");

		await expect(dialog).toBeHidden();
		await expect(page.getByRole("heading", { level: 2, name })).toBeVisible();

		await page.getByRole("button", { name: `More actions for ${name}` }).focus();
		await page.keyboard.press("Enter");
		await page.getByRole("menuitem", { name: "Delete group" }).focus();
		await page.keyboard.press("Enter");
		const confirm = page.getByRole("alertdialog");
		await expect(confirm).toBeVisible();
		await tabTo(page, confirm.getByRole("button", { name: /^Delete/u }));
		await page.keyboard.press("Enter");

		// The confirmation's title names the group too, and it stays through its exit transition.
		await expect(confirm).toBeHidden();
		await expect(page.getByRole("heading", { level: 2, name })).toBeHidden();
	});

	signedInTest("feedback is saved and reachable from the header", async ({ page }) => {
		await open(page, "/w/e2e/admin/members");
		await page
			.getByRole("banner")
			.getByRole("button", { name: "Send feedback about Hephaestus" })
			.focus();
		await page.keyboard.press("Enter");

		const dialog = page.getByRole("dialog", { name: "Send feedback" });
		await expect(dialog).toBeVisible();
		await tabTo(page, dialog.getByRole("textbox"));
		const message = `Let the keyboard reach every chart tooltip. ${randomUUID()}`;
		await page.keyboard.type(message);
		await tabTo(page, dialog.getByRole("button", { name: /^Send/u }));
		await page.keyboard.press("Enter");

		await expect(dialog).toBeHidden();
		await expect(page.getByText("Report sent", { exact: true })).toBeVisible();

		await page
			.getByRole("banner")
			.getByRole("button", { name: /^Account/u })
			.focus();
		await page.keyboard.press("Enter");
		await page.getByRole("menuitem", { name: "Your reports" }).focus();
		await page.keyboard.press("Enter");
		await expect(page.getByRole("heading", { level: 1, name: "Your reports" })).toBeVisible();
		await expect(page.getByText(message, { exact: true })).toBeVisible();
	});
});
