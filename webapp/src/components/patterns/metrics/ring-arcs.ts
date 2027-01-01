/** The ring is drawn on a circumference of 100, so the length of an arc is its share in percent. */
export const RING_CIRCUMFERENCE = 100;

/** The space between two neighbours. A part alone closes the ring. */
const GAP = 3;

/** The least length of an arc. A part that exists stays in view, as in `ShareBar`. */
const LEAST_ARC = 1.5;

export interface RingPart {
	key: string;
	value: number;
	/** A text colour class. The arc is painted with `currentColor`. */
	colorClass: string;
}

/**
 * One arc for each part with a value, in the given order. The gaps come off the ring first, and
 * the parts share what is left in proportion, so a small part is not drawn smaller than it is.
 */
export function ringArcs(parts: readonly RingPart[]) {
	const shown = parts.filter((part) => part.value > 0);
	const gap = shown.length > 1 ? GAP : 0;
	const room = RING_CIRCUMFERENCE - gap * shown.length;
	const total = shown.reduce((sum, part) => sum + part.value, 0);
	const atLeast = shown.filter((part) => (part.value / total) * room < LEAST_ARC);
	const roomOfOthers = room - atLeast.length * LEAST_ARC;
	const totalOfOthers = total - atLeast.reduce((sum, part) => sum + part.value, 0);
	let start = gap / 2;
	return shown.map((part) => {
		const length = atLeast.includes(part) ? LEAST_ARC : (part.value / totalOfOthers) * roomOfOthers;
		const arc = { key: part.key, colorClass: part.colorClass, length, offset: start };
		start += length + gap;
		return arc;
	});
}
