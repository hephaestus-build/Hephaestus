/** A wait belongs to the execution that requested it, including in a replay. */
export interface Moment {
	workspace: string;
	run: string;
	cause: string;
	step: string;
	until: number;
}

export function nextMoment(moments: Iterable<Moment>, limit: number) {
	let next = limit;
	for (const moment of moments) {
		next = Math.min(next, moment.until);
	}
	return next;
}

export function due<T extends Moment>(moments: Iterable<T>, at: number) {
	return Array.from(moments)
		.filter((moment) => moment.until <= at)
		.sort((a, b) => a.until - b.until || a.step.localeCompare(b.step));
}
