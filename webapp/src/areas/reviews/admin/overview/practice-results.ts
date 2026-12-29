import type { ReviewOverview, ReviewPracticeCounts } from "@/api/types.gen";

/** A practice in use, in the order that the workspace gives its practices. */
export interface PracticeInUse {
	slug: string;
	name: string;
}

/** The results that say met or not met. The other two outcomes decide nothing about the work. */
interface Decided {
	notMet: number;
	decided: number;
}

export interface PracticeResultsRow extends PracticeInUse {
	/** `null` when the server withholds one of the counts. */
	now: Decided | null;
	/** Absent when there is no earlier period. */
	before?: Decided | null;
	/** Results without met or not met, so that an empty row can say why it is empty. */
	undecided: number;
	markedIncorrect: number;
	/** So many results are marked incorrect that the criteria are the first suspect. */
	suspect: boolean;
}

/** One admin's single correction says little about a practice. A quarter of its results does. */
const SUSPECT = { marks: 5, share: 0.25 } as const;

function decidedOf(practice: ReviewPracticeCounts | undefined): Decided | null {
	if (!practice) {
		return { notMet: 0, decided: 0 };
	}
	const { met, notMet } = practice.results ?? { met: null, notMet: null };
	return met === null || notMet === null ? null : { notMet, decided: met + notMet };
}

/**
 * One row for each practice in use, also without a result. A practice that is no longer in use keeps
 * its row at the end while the period has results for it.
 */
export function practiceResultsRows(
	inUse: readonly PracticeInUse[],
	overview: ReviewOverview,
	previous?: ReviewOverview,
): PracticeResultsRow[] {
	const now = new Map(overview.practices.map((practice) => [practice.practiceSlug, practice]));
	const before = new Map(previous?.practices.map((practice) => [practice.practiceSlug, practice]));
	const known = new Set(inUse.map(({ slug }) => slug));
	const ended = overview.practices
		.filter(({ practiceSlug }) => !known.has(practiceSlug))
		.map(({ practiceSlug, practiceName }) => ({ slug: practiceSlug, name: practiceName }));
	return [...inUse, ...ended].map(({ slug, name }) => {
		const practice = now.get(slug);
		const decided = decidedOf(practice);
		const undecided =
			(practice?.results?.doesNotApply ?? 0) + (practice?.results?.couldNotDetermine ?? 0);
		const markedIncorrect = practice?.resultsMarkedIncorrect ?? 0;
		return {
			slug,
			name,
			now: decided,
			before: previous && decidedOf(before.get(slug)),
			undecided,
			markedIncorrect,
			suspect:
				decided !== null &&
				markedIncorrect >= SUSPECT.marks &&
				markedIncorrect >= SUSPECT.share * (decided.decided + undecided),
		};
	});
}
