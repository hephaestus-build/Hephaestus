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
	name: "Track deferred review requests",
	phases: [{ title: "Match requests to follow-up" }],
};

async function check(practice: Practice, person: Person | null) {
	const pr = work.as("scm.pull_request");
	const [discussion, reviews, issues, parts] = await Promise.all([
		pr.comments(),
		pr.reviews(),
		pr.linkedIssues(),
		work.parts({ sources: ["scm.pull-request.diff"] }),
	]);
	const data = {
		change: pr.record,
		discussion,
		reviews,
		issues,
		changedFiles: parts.flatMap(({ paths }) => paths),
	};
	return agent(
		`${judge(practice, person)}
Trace each substantive request through the discussion and the change. Check whether each deferred request has a tracked follow-up or a waiver. Use the linked issue records to check what the follow-up covers.`,
		{
			data,
			label: person?.name,
			schema: result,
		},
	);
}

export default (async ({ practices }) => perPerson(practices, check)) satisfies Workflow;
