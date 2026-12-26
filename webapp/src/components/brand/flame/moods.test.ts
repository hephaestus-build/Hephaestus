import { expect, it } from "vitest";
import { controlsOf, MOODS } from "./moods";

it("overrides only the requested controls and leaves the preset intact", () => {
	const preset = structuredClone(MOODS.glad);
	const overrides = {
		gaze: { x: 1, y: -1 },
		embers: 0,
		wink: -1,
		tilt: 0.45,
		squint: 0,
		lean: -0.18,
		stretch: 0.9,
		eyeOpenness: 0.74,
	};
	expect(controlsOf("glad", overrides)).toStrictEqual({ ...preset, ...overrides });
	expect(controlsOf("glad", {})).toStrictEqual(preset);
});

it("bounds extreme controls and falls back to the mood for invalid numbers", () => {
	expect(
		controlsOf("thinking", {
			gaze: { x: Infinity, y: 3 },
			speed: -1,
			warmth: Number.NaN,
			attention: 20,
			wink: -8,
			tilt: 10,
			stretch: 0,
			lean: 4,
			squint: 5,
			eyeOpenness: 9,
		}),
	).toStrictEqual({
		...MOODS.thinking,
		gaze: { x: MOODS.thinking.gaze.x, y: 1 },
		speed: 0,
		attention: 1,
		wink: -1,
		tilt: 1,
		stretch: 0.78,
		lean: 0.4,
		squint: 1,
		eyeOpenness: 1.4,
	});
});
