import { type MockInstance, spyOn } from "storybook/test";

const REDUCED_MOTION = "(prefers-reduced-motion: reduce)";

/** Set the preference for JavaScript and leave every other media query to the browser. */
export function withMotionPreference(reduceMotion: boolean) {
	return () => {
		const matchMedia = window.matchMedia.bind(window);
		const preference = reduceMotion ? "all" : "not all";
		const media = spyOn(window, "matchMedia").mockImplementation((query: string) =>
			matchMedia(query === REDUCED_MOTION ? preference : query),
		);
		return () => {
			media.mockRestore();
		};
	};
}

/** Record each target's scroll options and let the browser carry out the scroll. */
export function recordScrollIntoView() {
	let scroll: MockInstance<HTMLElement["scrollIntoView"]> | undefined;

	return {
		beforeEach(reduceMotion: boolean) {
			return () => {
				scroll = spyOn(HTMLElement.prototype, "scrollIntoView");
				const restoreMedia = withMotionPreference(reduceMotion)();
				return () => {
					scroll?.mockRestore();
					restoreMedia();
				};
			};
		},
		behaviorsFor(target: HTMLElement) {
			const mock = scroll?.mock;
			return mock?.calls.flatMap(([options], index) =>
				mock.contexts[index] === target
					? [typeof options === "object" ? options.behavior : undefined]
					: [],
			);
		},
	};
}
