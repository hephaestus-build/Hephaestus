import { clearAllMocks, configure } from "storybook/test";
import { afterEach, beforeEach, type MockInstance, vi } from "vitest";

import { ANIMATION_TIME_ATTRIBUTE } from "@/stories/animation-time";

/**
 * React reports duplicate or missing keys only on `console.error` and renders on. A row with a
 * shared key can be dropped or duplicated, so a story that logs one fails here.
 */
const KEY_ERRORS = [
	/Encountered two children with the same key/u,
	/Each child in a list should have a unique "key" prop/u,
];

/**
 * Every animation and transition here ends the moment it starts. A zero-duration animation applies its
 * end state when the style resolves, so an overlay never shows the opacity-0 first frame of its fade, in
 * which `toBeVisible()` reads it as hidden and fails by chance. The emulated reduced motion keeps fades,
 * so it does not prevent that frame. UI SDK's mount and unmount waits on `getAnimations()` resolve at
 * once. Two kinds of story still need time:
 * - one that tests a transition itself opts out with `withAnimationTime`;
 * - one that tests an overlay's arrival through UI SDK's `data-starting-style` frame, a lifecycle marker
 *   rather than a duration, waits with `expectSettledVisible`.
 * A popup holds that frame's styles until the next one, whatever the duration, so here the frame
 * starts opaque. Reduced motion leaves only the fade, and `translate` also centres a dialog.
 */
if (document.head.querySelector("style[data-story-no-animation-time]") === null) {
	const style = document.createElement("style");
	style.dataset.storyNoAnimationTime = "";
	const scope = `:root:not([${ANIMATION_TIME_ATTRIBUTE}])`;
	style.textContent = `${scope} *, ${scope} *::before, ${scope} *::after {
	animation-duration: 0s !important;
	animation-delay: 0s !important;
	transition-duration: 0s !important;
	transition-delay: 0s !important;
}
${scope} [data-starting-style] {
	opacity: 1 !important;
}`;
	document.head.append(style);
}

declare global {
	var __UI_SDK_STRICT__: boolean | undefined;
}
// A UI SDK development warning, such as a control without a name, fails the test that caused it.
globalThis.__UI_SDK_STRICT__ = true;

// UI SDK moves a drawer with the Web Animations API, which the stylesheet above cannot reach, so its
// timing is zeroed here too. `isolate: false` runs every story file in one page, so this patches once.
// oxlint-disable-next-line typescript/unbound-method -- called below with each element as `this`.
const timedAnimate = Element.prototype.animate;
function animateWithoutTime(
	this: Element,
	keyframes: Keyframe[] | PropertyIndexedKeyframes | null,
	options?: number | KeyframeAnimationOptions,
): Animation {
	if (document.documentElement.hasAttribute(ANIMATION_TIME_ATTRIBUTE)) {
		return timedAnimate.call(this, keyframes, options);
	}
	const timing = typeof options === "object" ? options : {};
	return timedAnimate.call(this, keyframes, { ...timing, duration: 0, delay: 0 });
}
if (timedAnimate.name !== animateWithoutTime.name) {
	Element.prototype.animate = animateWithoutTime;
}

// UI SDK keeps closed content such as a tooltip in the page with `hidden`, which no reader sees.
configure({ defaultIgnore: "script, style, [hidden], [hidden] *" });

let consoleErrors: MockInstance | undefined;

beforeEach(() => {
	clearAllMocks();
	consoleErrors = vi.spyOn(console, "error");
	// The UI SDK keeps its live regions on the document, outside any story's canvas, and makes a new one
	// on its next announcement when the old one is gone. Left in place, a region that an earlier story
	// filled is a `status` in a story that proves it shows none, which then fails by test order.
	for (const region of document.querySelectorAll("[data-ui-sdk-announcer]")) {
		region.remove();
	}
});

afterEach(() => {
	const keyErrors = (consoleErrors?.mock.calls ?? [])
		.map((args) => args.map(String).join(" "))
		.filter((text) => KEY_ERRORS.some((pattern) => pattern.test(text)));
	consoleErrors?.mockRestore();
	if (keyErrors.length > 0) {
		throw new Error(`React reported a key error:\n${keyErrors.join("\n")}`);
	}
});
