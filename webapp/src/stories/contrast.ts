/** The opaque sRGB colour that `color` shows over `ground`, read back from a 1×1 canvas. */
function shown(color: string, ground: string): [number, number, number] {
	const context = document.createElement("canvas").getContext("2d");
	if (context === null) {
		throw new Error("The story has no 2D canvas.");
	}
	for (const fill of [ground, color]) {
		context.fillStyle = fill;
		context.fillRect(0, 0, 1, 1);
	}
	const [r = 0, g = 0, b = 0] = context.getImageData(0, 0, 1, 1).data;
	return [r, g, b];
}

const luminance = ([r, g, b]: [number, number, number]) => {
	const [lr = 0, lg = 0, lb = 0] = [r, g, b].map((channel) => {
		const value = channel / 255;
		return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
	});
	return 0.2126 * lr + 0.7152 * lg + 0.0722 * lb;
};

/**
 * The WCAG contrast ratio of `foreground` as it shows over the opaque `background`. A translucent
 * foreground, such as the default focus halo, is blended over the background first.
 */
export function contrastRatio(foreground: string, background: string): number {
	const [light, dark] = [
		luminance(shown(foreground, background)),
		luminance(shown(background, background)),
	].sort((a, b) => b - a);
	return ((light ?? 0) + 0.05) / ((dark ?? 0) + 0.05);
}
