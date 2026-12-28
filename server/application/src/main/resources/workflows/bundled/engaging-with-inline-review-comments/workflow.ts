import {
	agent,
	judge,
	perPerson,
	result,
	work,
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
	const data = { change: pr.record, discussion, reviews, commits };
	return agent(
		`${judge(practice, person)}
Identify each substantive reviewer request, then trace replies, thread resolution and later commits. Use comment and commit dates to check the order. Treat requests after the merge or close separately.`,
		{
			data,
			label: person?.name,
			schema: result,
		},
	);
}

export default (async ({ practices }) => perPerson(practices, check)) satisfies Workflow;
