import type { PracticeGuide, PracticeVisual } from "@/api/types.gen";

/** The form holds an absent visual or guide as empty text, so its controls stay controlled. */
export const NO_VISUAL: PracticeVisual = { svg: "", alt: "" };
export const NO_GUIDE: PracticeGuide = { markdown: "", figures: {} };

export function hasVisual(visual: PracticeVisual): boolean {
	return visual.svg.trim().length > 0;
}

export function hasGuide(guide: PracticeGuide): boolean {
	return guide.markdown.trim().length > 0 || Object.keys(guide.figures).length > 0;
}

/** The address that a guide writes for one of its figures. */
export function guideFigurePath(name: string): string {
	return `figures/${name}.svg`;
}
