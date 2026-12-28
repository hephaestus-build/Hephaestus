import { agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Confirm the linked outcome when the change merges",
	phases: [{ title: "Check the outcome record" }],
};

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const linked = await pr.linkedIssues();
	const { general } = await pr.comments();
	const merge = Date.parse(change.mergedAt ?? "");
	if (!linked || !Number.isFinite(merge)) {
		throw new Error("The linked issue or merge time is unavailable.");
	}
	const discussion = general?.map((note) => {
		const time = Date.parse(note.createdAt ?? "");
		return {
			...note,
			byAuthor: note.author !== undefined && note.author === change.author,
			afterMerge: Number.isFinite(time) ? time > merge : null,
		};
	});
	const paths = [...pr.change.files.keys()];
	const facts = JSON.stringify({
		change,
		items: linked.items,
		otherRepositories: linked.otherRepositories,
		discussion: discussion ?? null,
		paths,
	});
	return agent(
		`${judge(practice)}\nMatch the adopted outcome items to what the issue, handoff and discussion record.`,
		{
			phase: "Check the outcome record",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
		},
	);
}
