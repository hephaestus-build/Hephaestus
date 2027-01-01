import { expect, waitFor } from "storybook/test";
import { contrastRatio } from "@/stories/contrast";

/** Compose each surface, including translucent badges, over the side of the frame it occupies. */
function ground(node: Element, frame: Element) {
	const layers: string[] = [];
	for (let el: Element | null = node; el; el = el.parentElement) {
		const style = getComputedStyle(el);
		if (style.backgroundImage !== "none") {
			return;
		}
		layers.push(style.backgroundColor);
		if (el === frame) {
			break;
		}
	}
	const canvas = document.createElement("canvas");
	canvas.width = 1;
	canvas.height = 1;
	const context = canvas.getContext("2d");
	if (!context) {
		throw new Error("Cannot read the sample background.");
	}
	for (const layer of layers.reverse()) {
		context.fillStyle = layer;
		context.fillRect(0, 0, 1, 1);
	}
	const [r = 0, g = 0, b = 0, a] = context.getImageData(0, 0, 1, 1).data;
	if (a !== 255) {
		return;
	}
	return `rgb(${r},${g},${b})`;
}

function inspectContrast(root: Element) {
	const failures = new Set<string>();
	const frames = root.querySelectorAll<HTMLElement>("[data-source] figure > div > [role='group']");
	for (const frame of frames) {
		const name = frame.getAttribute("aria-label") ?? "Sample";
		if (ground(frame, frame) === undefined) {
			failures.add(`${name} has no opaque background`);
			continue;
		}
		const walker = document.createTreeWalker(frame, NodeFilter.SHOW_TEXT);
		for (let text = walker.nextNode(); text; text = walker.nextNode()) {
			const el = text.parentElement;
			if (
				!el ||
				(text.textContent?.trim().length ?? 0) === 0 ||
				el.closest("svg,.sr-only,style") ||
				!el.checkVisibility({ visibilityProperty: true })
			) {
				continue;
			}
			const style = getComputedStyle(el);
			const backdrop = ground(el, frame);
			if (backdrop === undefined) {
				continue;
			}
			const size = Number.parseFloat(style.fontSize);
			const required =
				size >= 24 || (Number.parseInt(style.fontWeight, 10) >= 700 && size >= 18.67) ? 3 : 4.5;
			const ratio = contrastRatio(style.color, backdrop);
			if (ratio < required) {
				failures.add(
					`${name} · ${text.textContent?.trim().slice(0, 32) ?? ""} · ${style.color} on ${backdrop} · ${ratio.toFixed(2)}`,
				);
			}
		}
	}
	return { frames: frames.length, failures: [...failures] };
}

/** A pair mounts both color schemes, even on a phone where they stack vertically. */
export async function checkPairs(root: Element, count: number) {
	await waitFor(
		async () => expect(root.querySelectorAll("[data-source] figure")).toHaveLength(count),
		{
			timeout: 15_000,
		},
	);
	const { frames, failures } = inspectContrast(root);
	await expect(frames).toBe(2 * count);
	await expect(failures).toStrictEqual([]);
}

export async function checkBoard({ canvasElement }: { canvasElement: HTMLElement }) {
	return checkPairs(canvasElement, 3);
}
