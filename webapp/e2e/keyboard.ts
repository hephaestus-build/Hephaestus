import { expect, type Locator, type Page } from "@playwright/test";

// More stops than any page has, so a page Tab cannot leave is told from a long one.
const MAX_TAB_STOPS = 400;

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
export async function walkTabOrder(page: Page) {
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

/**
 * Presses Tab, or Shift+Tab for a control above the focus, until the control has focus, the way a person without a
 * pointer reaches it. A control that already has focus, such as the field a panel opens on, needs no press: without a
 * focus trap, a press would leave it for the page.
 */
export async function tabTo(page: Page, target: Locator, key: "Tab" | "Shift+Tab" = "Tab") {
	for (let step = 0; step < 60; step += 1) {
		if (await target.evaluate((element) => element === document.activeElement)) {
			return;
		}
		await page.keyboard.press(key);
	}
	throw new Error("Tab never reached the control");
}

/**
 * The room the focus ring needs beside its control, in CSS pixels: a control flush with the edge of the window shows
 * only part of its ring.
 */
const RING = 2;

/** Whether the second box comes after the first when the page is read by rows, from left to right. */
function readsAfter(
	before: { x: number; y: number; height: number },
	after: { x: number; y: number; height: number },
) {
	const sameRow = after.y < before.y + before.height && before.y < after.y + after.height;
	return sameRow ? after.x > before.x : after.y > before.y;
}

/** The control's box in the page, wherever the page is scrolled to. */
async function boxOf(control: Locator) {
	return control.evaluate((element) => {
		const { x, y, width, height } = element.getBoundingClientRect();
		return { x: x + window.scrollX, y: y + window.scrollY, width, height };
	});
}

/**
 * Tab goes from the skip link through exactly these controls and then leaves the page's content, Shift+Tab goes back
 * the same way, each stop shows its focus, and the order is the order in which the page reads.
 */
export async function expectTabOrder(page: Page, controls: readonly Locator[]) {
	// `scroll-smooth` is on the root, and a focused control is still moving while it scrolls.
	await page.addStyleTag({ content: "html { scroll-behavior: auto !important; }" });
	const main = page.getByRole("main");
	const width = page.viewportSize()?.width ?? 0;
	await page.getByRole("link", { name: "Skip to main content" }).focus();

	let previous: Awaited<ReturnType<typeof boxOf>> | undefined;
	for (const control of controls) {
		await page.keyboard.press("Tab");
		await expect(control).toBeFocused();
		await expect(async () => {
			const stop = await inspectFocus(page);
			expect(stop?.problem).toBeUndefined();
		}).toPass({ timeout: 5000 });
		const box = await boxOf(control);
		expect(box.x, `${String(control)}: room for the focus ring`).toBeGreaterThanOrEqual(RING);
		expect(box.x + box.width, `${String(control)}: room for the focus ring`).toBeLessThanOrEqual(
			width - RING,
		);
		if (previous !== undefined) {
			expect(readsAfter(previous, box), `${String(control)} is in reading order`).toBe(true);
		}
		previous = box;
	}
	await page.keyboard.press("Tab");
	await expect(main.locator(":focus")).toHaveCount(0);

	await controls.at(-1)?.focus();
	for (const control of controls.slice(0, -1).toReversed()) {
		await page.keyboard.press("Shift+Tab");
		await expect(control).toBeFocused();
	}
	await page.keyboard.press("Shift+Tab");
	await expect(main.locator(":focus")).toHaveCount(0);
}

/**
 * Nothing of the page's content is cut, covered or out of reach at the window's width: the page does not scroll
 * sideways, no text ends outside the window or outside a box that clips it, and no two controls overlap.
 */
export async function expectFits(page: Page) {
	await expect
		.poll(async () =>
			page.evaluate(() => {
				const root = document.documentElement;
				const main = document.querySelector("main");
				if (main === null) {
					return ["no main"];
				}
				const found: string[] = [];
				if (root.scrollWidth > root.clientWidth) {
					found.push(`the page scrolls sideways by ${root.scrollWidth - root.clientWidth}px`);
				}
				const texts = document.createTreeWalker(main, NodeFilter.SHOW_TEXT);
				for (let node = texts.nextNode(); node !== null; node = texts.nextNode()) {
					const parent = node.parentElement;
					const text = node.textContent?.trim() ?? "";
					if (
						parent === null ||
						text === "" ||
						!parent.checkVisibility() ||
						parent.closest(".sr-only")
					) {
						continue;
					}
					const range = document.createRange();
					range.selectNodeContents(node);
					const box = range.getBoundingClientRect();
					if (box.left < -0.5 || box.right > root.clientWidth + 0.5) {
						found.push(`outside the window: ${text.slice(0, 40)}`);
					}
					for (
						let around: Element | null = parent;
						around !== null && around !== main;
						around = around.parentElement
					) {
						const frame: DOMRect = around.getBoundingClientRect();
						const clips: boolean = getComputedStyle(around).overflowX !== "visible";
						// Text past its button's edge is not clipped, but it lies on what is beside the button.
						if (
							(clips || around.matches("button")) &&
							(box.right > frame.right + 1 || box.left < frame.left - 1)
						) {
							found.push(`cut by its ${around.tagName.toLowerCase()}: ${text.slice(0, 40)}`);
						}
					}
				}
				const controls = [
					...main.querySelectorAll("a[href], button, summary, [role=checkbox], [role=radio]"),
				].filter((control) => control.checkVisibility());
				for (const [index, control] of controls.entries()) {
					const one = control.getBoundingClientRect();
					for (const other of controls.slice(index + 1)) {
						const two = other.getBoundingClientRect();
						const wide = Math.min(one.right, two.right) - Math.max(one.left, two.left);
						const high = Math.min(one.bottom, two.bottom) - Math.max(one.top, two.top);
						if (wide > 1 && high > 1 && !control.contains(other)) {
							found.push(
								`"${control.textContent.trim().slice(0, 40)}" overlaps "${other.textContent.trim().slice(0, 40)}"`,
							);
						}
					}
				}
				return found;
			}),
		)
		.toEqual([]);
}
