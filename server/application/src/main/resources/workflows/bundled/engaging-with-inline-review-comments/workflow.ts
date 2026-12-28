import {
	agent,
	judge,
	parallel,
	result,
	work,
	z,
	type Person,
	type Practice,
	type Workflow,
} from "@hephaestus/workflow";

export const meta = {
	name: "Respond to each review comment",
	phases: [{ title: "Match reviewer requests to responses" }],
};

async function check(practice: Practice, person: Person | null) {
	const pr = work.as("scm.pull_request");
	const [discussion, reviews, commits] = await Promise.all([
		pr.comments(),
		pr.reviews(),
		pr.commits(),
	]);
	const facts = JSON.stringify({ change: pr.record, discussion, reviews, commits });
	return agent(
		`${judge(practice, person)}
Identify each substantive reviewer request, then trace replies, thread resolution and later commits. Use comment and commit dates to check the order. Treat requests after the merge or close separately.`,
		{
			data: z.json().parse(JSON.parse(facts)),
			label: person?.name,
			schema: result,
		},
	);
}

export default (async ({ practices }) => {
	const answers = await parallel(
		practices.flatMap((practice) =>
			(practice.people.length === 0 ? [null] : practice.people).map((person) => async () => ({
				...(await check(practice, person)),
				practice: practice.key,
				person: person?.id ?? null,
			})),
		),
	);
	return answers.filter((answer) => answer !== null);
}) satisfies Workflow;
