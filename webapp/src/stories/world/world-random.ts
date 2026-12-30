/**
 * The seeded random source of the story world. `Math.random` gives another world on each load, so
 * a story, a screenshot and a test would never agree.
 */
export interface Random {
	/** A number in [0, 1). */
	next: () => number;
	/** A whole number from `min` to `max`, both included. */
	int: (min: number, max: number) => number;
	chance: (probability: number) => boolean;
	pick: <T>(values: readonly T[]) => T;
	weighted: <T>(values: readonly T[], weight: (value: T) => number) => T;
	/** A value with the given median; `sigma` sets how long the tail is. */
	logNormal: (median: number, sigma: number) => number;
	/** The value of the first step whose limit is above a new roll, or `rest`. */
	byRoll: <T>(steps: readonly (readonly [number, T])[], rest: T) => T;
	/** An independent source. A new consumer with its own label leaves the other sequences as they are. */
	fork: (label: string) => Random;
}

// The Lehmer generator in plain arithmetic: each product stays below 2^53.
const MODULUS = 2_147_483_647;
const MULTIPLIER = 48_271;

function hash(text: string): number {
	let value = 7;
	for (const character of text) {
		value = (value * 31 + (character.codePointAt(0) ?? 0)) % MODULUS;
	}
	return value;
}

export function createRandom(seed: number): Random {
	let state = (Math.abs(Math.trunc(seed)) % (MODULUS - 1)) + 1;
	const step = () => {
		state = (state * MULTIPLIER) % MODULUS;
		return state;
	};
	// Seeds that lie close together give first values that lie close together.
	for (let warmUp = 0; warmUp < 8; warmUp += 1) {
		step();
	}
	const next = () => (step() - 1) / (MODULUS - 1);
	const pick = <T>(values: readonly T[]): T => {
		const value = values[Math.floor(next() * values.length)];
		if (value === undefined) {
			throw new Error("The story world picked from an empty list.");
		}
		return value;
	};
	return {
		next,
		int: (min, max) => min + Math.floor(next() * (max - min + 1)),
		chance: (probability) => next() < probability,
		pick,
		weighted: (values, weight) => {
			let total = 0;
			for (const value of values) {
				total += Math.max(0, weight(value));
			}
			let rest = next() * total;
			for (const value of values) {
				rest -= Math.max(0, weight(value));
				if (rest < 0) {
					return value;
				}
			}
			return pick(values);
		},
		logNormal: (median, sigma) => {
			const normal = Math.sqrt(-2 * Math.log(1 - next())) * Math.cos(2 * Math.PI * next());
			return median * Math.exp(sigma * normal);
		},
		byRoll: (steps, rest) => {
			const roll = next();
			for (const [limit, value] of steps) {
				if (roll < limit) {
					return value;
				}
			}
			return rest;
		},
		fork: (label) => createRandom(hash(`${seed}:${label}`)),
	};
}
