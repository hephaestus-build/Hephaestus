import type { MentoringRun } from "@/api/types.gen";
import { hoursBefore } from "@/stories/story-clock";

const changes = {
	practiceName: "Explain the change",
	practiceSlug: "explain-the-change",
	week: "2026-10-12",
	pieces: 6,
	answered: 4,
	addressed: 1,
	disagree: 3,
	delivered: 4,
	withheld: 2,
	met: 1,
	notMet: 2,
};
export const weeks = [
	{
		...changes,
		practiceName: "Include tests with the change",
		practiceSlug: "ships-tests-with-the-change",
		pieces: 9,
		answered: 3,
		addressed: 2,
		disagree: 0,
		delivered: 4,
		withheld: 1,
		met: 2,
		notMet: 1,
	},
	changes,
	{
		...changes,
		week: "2026-11-09",
		pieces: 4,
		answered: 2,
		addressed: 2,
		disagree: 0,
		delivered: 3,
		withheld: 1,
		met: 2,
		notMet: 0,
	},
	{
		...changes,
		practiceName: "Cite the source",
		practiceSlug: "cite-the-source",
		pieces: 3,
		answered: 0,
		addressed: 0,
		disagree: 0,
		delivered: 3,
		withheld: 0,
		met: 0,
		notMet: 0,
	},
];
const statuses: MentoringRun["status"][] = [
	"RUNNING",
	"COMPLETED",
	"DEADLINE",
	"CANCELLED",
	"FAILED",
	"QUEUED",
];
export const rows: MentoringRun[] = statuses.map((status, index) => ({
	id: `run-${index}`,
	reviewId: index === 1 ? "11111111-1111-1111-1111-111111111111" : undefined,
	status,
	source: index % 2 === 0 ? "MESSAGE" : "REVIEW",
	participant: index % 2 === 0 ? "Alex Rivera" : "Mina Park",
	createdAt: hoursBefore(index + 1),
	startedAt: status === "QUEUED" ? undefined : hoursBefore(index + 1),
	endedAt:
		status === "RUNNING" || status === "QUEUED"
			? undefined
			: new Date(hoursBefore(index + 1).getTime() + 55_000),
	models: status === "QUEUED" ? undefined : "GPT-4o mini",
	cost: status === "COMPLETED" ? 0.026 : undefined,
}));

export const noUsage = {
	status: "ready" as const,
	partialHistory: false,
	rows: [],
	total: { runs: 0, tokens: 0, confirmedUsd: 0, unmeasured: 0 },
};

export const usage = {
	...noUsage,
	rows: [
		{
			person: "Alex Rivera",
			afterReview: false,
			runs: 3,
			tokens: 8230,
			confirmedUsd: 0,
			unmeasured: 1,
			lastRun: hoursBefore(1),
		},
		{
			afterReview: true,
			runs: 2,
			tokens: 5480,
			confirmedUsd: 0.026,
			unmeasured: 0,
			lastRun: hoursBefore(2),
		},
	],
	total: { runs: 5, tokens: 13_710, confirmedUsd: 0.026, unmeasured: 1 },
};
