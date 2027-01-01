import {
	agent,
	evidence as quoteSchema,
	judge,
	parallel,
	perPerson,
	reviewCheck,
	work,
	z,
	type Workflow,
} from "@hephaestus/workflow";

export const meta = {
	name: "Ask questions a teammate can answer",
	phases: [{ title: "Check each author’s questions" }],
};

export default (async ({ practices }) => {
	const { messages, truncated } = work.as("conversation").record;
	if (truncated) {
		throw new Error("Could not read the whole thread.");
	}
	const readable = messages
		.filter((turn) => !turn.leftOut && (turn.text?.trim().length ?? 0) > 0)
		.map(({ by, evidence }) => ({ by, evidence }));
	const parts = await work.parts();
	const separate = parts.length > 1 ? parts : [];
	const excerpts = await parallel(
		separate.map(
			(part) => async () =>
				agent(
					"Quote each question, its context and requests for clarification in turn order. Keep the message paths.",
					{
						work: part,
						label: part.title,
						schema: z.object({ quotes: z.array(quoteSchema) }),
					},
				),
		),
	);
	if (excerpts.includes(null)) {
		throw new Error("Could not read all parts of the thread.");
	}
	const quotes = Map.groupBy(
		excerpts.flatMap((part) => part?.quotes ?? []),
		(place) => place.path,
	);
	const turns =
		parts.length <= 1
			? readable
			: readable.flatMap(({ by, evidence: place }) =>
					(quotes.get(place.path) ?? []).map((quote) => ({ by, evidence: quote })),
				);
	return perPerson(practices, async (practice, person) => {
		const own = new Set(
			readable.filter(({ by }) => by === person?.id).map(({ evidence }) => evidence.path),
		);
		if (person === null || own.size === 0) {
			throw new Error("No readable turn identifies the author of the question.");
		}
		return agent(
			`${judge(practice, person)}\nUse by to identify the person. Read the turns in order. When the data are excerpts, read the whole thread before you conclude that context is missing. Quote this person’s question first. If you give an example, quote this person’s own turn. Other turns can supply context.`,
			{
				schema: reviewCheck,
				data: { excerpts: parts.length > 1, turns },
				check(answer) {
					if (answer.outcome !== "NOT_MET" && answer.outcome !== "MET") {
						return;
					}
					if (
						answer.outcome === "MET" &&
						answer.example &&
						!own.has(answer.example.evidence.path)
					) {
						return "Quote this person’s own turn in the example or omit the example.";
					}
					const first =
						answer.outcome === "NOT_MET"
							? answer.findings.map(({ evidence }) => evidence[0])
							: [answer.evidence?.[0]];
					return first.some((place) => !place || !own.has(place.path))
						? "Quote the question from this person’s own turn first."
						: undefined;
				},
			},
		);
	});
}) satisfies Workflow;
