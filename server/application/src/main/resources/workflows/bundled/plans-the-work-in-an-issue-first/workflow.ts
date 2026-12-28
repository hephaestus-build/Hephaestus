import { notRead, agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Open the issue before committing",
	phases: [{ title: "Compare issue and commit dates" }],
};

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const commits = await pr.commits();
	const linked = await pr.linkedIssues();
	if (!commits || !linked) {
		notRead("The linked issue or commit record is unavailable.");
	}

	// A bare mention is useful context. Only an adopted issue can make this source necessary.
	const body = (change.body ?? "").replaceAll(
		/<!--[\s\S]*?-->|^\s*```[^\n]*\n[\s\S]*?^\s*```[^\n]*|^\s*>.*$|`[^`\n]+`/gmu,
		" ",
	);
	const adoption =
		/\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?|implement(?:s|ed)?|address(?:es|ed)?)\s*:?\s*(?<repo>[\w.-]+(?:\/[\w.-]+)+)?#(?<number>[1-9]\d*)(?![\w]|\.\d)/giu;
	const adopted = [...body.matchAll(adoption), ...(change.title ?? "").matchAll(adoption)];
	const own = change.repository_full_name.toLowerCase();
	const numbers = new Set(
		adopted
			.filter((match) => (match.groups?.repo ?? own).toLowerCase() === own)
			.map((match) => Number(match.groups?.number)),
	);
	const qualified = new Set(
		adopted.flatMap(({ groups }) =>
			groups?.repo === undefined || groups.number === undefined
				? []
				: [`${groups.repo.toLowerCase()}#${groups.number}`],
		),
	);
	const branchIssue = /(?:^|\/)(?<number>[1-9]\d*)-/u.exec(change.source_branch)?.groups?.number;
	const titleIssue = /^\s*\[?#(?<number>[1-9]\d*)(?![\w]|\.\d)/u.exec(change.title ?? "")?.groups
		?.number;
	for (const reference of [branchIssue, titleIssue]) {
		if (reference !== undefined) {
			numbers.add(Number(reference));
		}
	}
	if (
		linked.unresolved.some((number) => numbers.has(number)) ||
		linked.otherRepositories.some(
			({ reference, closing }) => closing || qualified.has(reference.toLowerCase()),
		) ||
		linked.items.some(
			(item) => item.leftOut === true && (item.how === "closesOnMerge" || numbers.has(item.number)),
		)
	) {
		return notRead(
			"scm.linked-work-items: The capture does not include an issue this change adopts.",
		);
	}

	const authored = commits.map((commit) => ({ commit, time: Date.parse(commit.authoredAt) }));
	let first: (typeof authored)[number] | null = null;
	if (authored.every(({ time }) => Number.isFinite(time))) {
		for (const row of authored) {
			if (first === null || row.time < first.time) {
				first = row;
			}
		}
	}
	const items = linked.items.map((item) => {
		const opened = Date.parse(item.createdAt ?? "");
		const openedNoLaterThanFirstCommit =
			first && Number.isFinite(opened) ? opened <= first.time : null;
		return { ...item, openedNoLaterThanFirstCommit };
	});
	const facts = JSON.stringify({
		change,
		firstCommit: first?.commit ?? null,
		items,
		unresolved: linked.unresolved,
		otherRepositories: linked.otherRepositories,
		commitsWithoutAuthorDate: authored
			.filter(({ time }) => !Number.isFinite(time))
			.map(({ commit }) => commit.evidence),
	});
	return agent(
		`${judge(practice)}\nIdentify the issue this change implements, then use its comparison with the first commit.`,
		{
			phase: "Compare issue and commit dates",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
		},
	);
}
