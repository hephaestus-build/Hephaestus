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
	const atLeast = new Set<RingPart>();
	const share = (part: RingPart) => {
		const totalOfOthers = shown
			.filter((other) => !atLeast.has(other))
			.reduce((sum, other) => sum + other.value, 0);
		return (part.value / totalOfOthers) * (room - atLeast.size * LEAST_ARC);
	};
	// A part with the least arc takes room from the others. That can push another part below the
	// least arc, so the check repeats until no part falls below it.
	for (
		let short = shown.filter((part) => share(part) < LEAST_ARC);
		short.length > 0;
		short = shown.filter((part) => !atLeast.has(part) && share(part) < LEAST_ARC)
	) {
		for (const part of short) {
			atLeast.add(part);
		}
	}
	let start = gap / 2;
	return shown.map((part) => {
		const length = atLeast.has(part) ? LEAST_ARC : share(part);
		const arc = { key: part.key, colorClass: part.colorClass, length, offset: start };
		start += length + gap;
		return arc;
	});
}
