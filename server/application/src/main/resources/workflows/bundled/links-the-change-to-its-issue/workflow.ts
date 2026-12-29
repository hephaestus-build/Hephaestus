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
	name: "Link the change to its issue",
	phases: [{ title: "Match issue references to targets" }],
};

async function check(practice: Practice, person: Person | null) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const linked = await pr.linkedIssues();
	const series = await pr.commits();
	const commits = new Map(series?.map((commit) => [commit.sha, commit]));
	const references = linked?.references.map((ref) => {
		const source = ref.field === "message" ? commits.get(ref.commit) : undefined;
		const value = ref.field === "message" ? source?.message : change[ref.field];
		const place = ref.field === "message" ? source?.evidence : pr.evidence(ref.field);
		if (value === undefined || value === null || ref.end > value.length || place === undefined) {
			throw new Error("The captured issue reference has no source text.");
		}
		const text = value.slice(ref.start, ref.end);
		return { ...ref, text, evidence: { ...place, quote: text } };
	});
	const data = { change, ...linked, references };
	return agent(
		`${judge(practice, person)}\nVerify each plausible reference against its own issue. The target is an index into items. If the target is absent, the capture did not match the reference. If leftOut is true, the issue text is unavailable.`,
		{
			phase: "Match issue references to targets",
			data,
			schema: result,
			label: person?.name,
		},
	);
}

export default (async ({ practices }) => perPerson(practices, check)) satisfies Workflow;
