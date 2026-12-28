import { agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Account for linked acceptance criteria",
	phases: [{ title: "Match the handoff to the issue" }],
};

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const linked = await pr.linkedIssues();
	const paths = [...pr.change.files.keys()];
	const items = linked?.items.map((item) => ({
		...item,
		providerClosingCandidate: item.how === "closesOnMerge",
		checklist: item.body.split(/\r?\n/u).flatMap((line) => {
			const task = /^\s*(?:[-*+]|\d+[.)])\s+\[(?<mark>[ xX])\]\s+\S/u.exec(line);
			return task ? [{ line, checked: task.groups?.mark !== " " }] : [];
		}),
	}));
	const facts = JSON.stringify({
		change,
		items: items ?? null,
		otherRepositories: linked?.otherRepositories ?? [],
		paths,
	});
	return agent(
		`${judge(practice)}\nMatch the handoff to the criteria of each issue this change closes.`,
		{
			phase: "Match the handoff to the issue",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
		},
	);
}
