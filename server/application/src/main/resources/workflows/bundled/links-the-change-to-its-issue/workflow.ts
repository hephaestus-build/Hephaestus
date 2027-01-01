import {
	agent,
	judge,
	perPerson,
	reviewCheck,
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
	const targets = new Map(
		linked?.items.flatMap((item, index) =>
			item.local === true ? [[item.number, index] as const] : [],
		),
	);
	const references = [
		...(linked?.references ?? []).map((ref) => ({
			ref,
			value: change[ref.field],
			place: pr.evidence(ref.field),
		})),
		...(series ?? []).flatMap((commit) =>
			commit.references.map((ref) => ({ ref, value: commit.message, place: commit.evidence })),
		),
	].map(({ ref, value, place }) => {
		if (value === undefined || value === null || ref.end > value.length) {
			throw new Error("The captured issue reference has no source text.");
		}
		const text = value.slice(ref.start, ref.end);
		const target = ref.local ? targets.get(ref.number) : undefined;
		return { ...ref, text, target, evidence: { ...place, quote: text } };
	});
	const data = { change, ...linked, references };
	return agent(
		`${judge(practice, person)}\nVerify each plausible reference against its own issue. The target is an index into items. If the target is absent, the capture did not match the reference. If leftOut is true, the issue text is unavailable.`,
		{
			phase: "Match issue references to targets",
			data,
			schema: reviewCheck,
			label: person?.name,
		},
	);
}

export default (async ({ practices }) => perPerson(practices, check)) satisfies Workflow;
