import type { Reader } from "../../docker/agents/practice-scripts/host/contract.ts";
import { type connection, writeSyntheticFeedback } from "./live.ts";

const practice = {
	key: "record-retry-outcomes",
	name: "Record retry outcomes",
	text: "Record the final outcome of each retry path so an operator can trace a failure.",
};

function reader(id: string, place: Reader["place"], person: string, fact: string): Reader {
	const result = (item: string) => ({
		id: `${id}-${item}`,
		practice,
		outcome: "NOT_MET",
		reason: `The ${item} exercise loses the final retry outcome for ${fact}.`,
		problems: [
			{
				what: "The retry outcome is missing",
				why: `An operator has no record of the final result for ${fact}.`,
				severity: "MAJOR",
				evidence: [],
			},
		],
	});
	return {
		id,
		person,
		place,
		results: place === "WORK" ? [result("retry")] : [result("import"), result("export")],
		said: [],
	};
}

const allow = async () => undefined;

export async function feedbackProof(options: ReturnType<typeof connection>) {
	const work = reader("work", "WORK", "1", "the public retry queue");
	const first = reader("page-one", "PAGE", "1", "marigold-checkpoint");
	const second = reader("page-two", "PAGE", "2", "violet-checkpoint");
	const nothing = {
		...work,
		results: [
			{
				id: "met",
				practice,
				outcome: "MET",
				reason: "The work records every retry outcome.",
				problems: [],
			},
		],
	};
	const rows = [
		{ case: "work", ...(await writeSyntheticFeedback([work], options, allow)) },
		{
			case: "two-private-readers",
			...(await writeSyntheticFeedback([work, first, second], options, allow)),
		},
		{ case: "nothing-to-say", ...(await writeSyntheticFeedback([nothing], options, allow)) },
		{
			case: "failed-call",
			...(await writeSyntheticFeedback([work], { ...options, calls: 1 }, allow, work.id)),
		},
	];
	const byReader = rows[1]?.readers ?? [];
	const output = rows.map((row) => ({
		...row,
		readers: row.readers.map((each) => ({ ...each, requestedModel: options.model.id })),
	}));
	return {
		cases: output,
		privacy: {
			absentFromWork: !/marigold-checkpoint|violet-checkpoint/iu.test(
				JSON.stringify(byReader[0]?.answer ?? null),
			),
			absentFromFirstPage: !/violet-checkpoint/iu.test(JSON.stringify(byReader[1]?.answer ?? null)),
			absentFromSecondPage: !/marigold-checkpoint/iu.test(
				JSON.stringify(byReader[2]?.answer ?? null),
			),
		},
	};
}
