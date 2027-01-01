import {
	agent,
	evidence,
	judge,
	parallel,
	perPerson,
	reviewCheck,
	work,
	z,
	type Workflow,
} from "@hephaestus/workflow";

export const meta = {
	name: "Record the outcome of a closed issue",
	phases: [{ title: "Read the issue and discussion" }, { title: "Check the outcome" }],
};

export default (async ({ practices }) => {
	const issue = work.as("scm.issue");
	const { state } = issue.record;
	if (state === "OPEN") {
		return perPerson(practices, async () => ({
			outcome: "DOES_NOT_APPLY",
			reason: "The issue is open.",
			evidence: [issue.evidence("state")],
		}));
	}
	if (state === "UNKNOWN") {
		return perPerson(practices, async () => ({
			outcome: "COULD_NOT_DETERMINE",
			reason: "The issue record does not say whether the issue is closed.",
			evidence: [issue.evidence("state")],
		}));
	}
	const parts = await work.parts();
	const separate = parts.length > 1 ? parts : [];
	const notes = await parallel(
		separate.map(
			(part) => async () =>
				agent(
					"Quote each requested outcome, tick, confirmation, deferral and change of disposition. Keep authors and dates. Decide nothing.",
					{
						work: part,
						label: part.title,
						phase: "Read the issue and discussion",
						schema: z.object({ statements: z.array(evidence) }),
					},
				),
		),
	);
	if (notes.includes(null)) {
		throw new Error("Could not read the whole issue and discussion.");
	}
	return perPerson(practices, async (practice, person) =>
		agent(
			`${judge(practice, person)}\nFor MET, quote the tick or confirmation from description.md or comments.json. Read the surrounding text for a change of disposition.`,
			{
				work: parts.length <= 1 ? parts : undefined,
				data: { state: issue.evidence("state"), notes },
				phase: "Check the outcome",
				schema: reviewCheck,
				check: (answer) =>
					answer.outcome === "MET" &&
					answer.evidence?.some(
						({ path }) =>
							path.endsWith("/description.md") ||
							path.endsWith("/metadata.json#/body") ||
							/\/comments\.json(?:#\/\d+\/body)?$/u.test(path),
					) !== true
						? "Quote the authored record of the outcome in the body or discussion."
						: undefined,
			},
		),
	);
}) satisfies Workflow;
