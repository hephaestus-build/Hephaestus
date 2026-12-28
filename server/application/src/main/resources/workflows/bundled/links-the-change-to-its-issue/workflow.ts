import { notRead, agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Link the change to its issue",
	phases: [{ title: "Match issue references to targets" }],
};

function targetKey(origin: string, repository: string, number: number) {
	return `${origin.toLowerCase()}/${repository.toLowerCase()}#${number}`;
}

function issueTarget(url: string) {
	const match =
		/^(?<origin>https?:\/\/[^/]+)\/(?<repository>.+?)\/(?:-\/)?(?:issues|work_items)\/(?<number>\d+)(?:[?#].*)?$/iu.exec(
			url,
		);
	const { origin, repository, number } = match?.groups ?? {};
	if (origin === undefined || repository === undefined || number === undefined) {
		return null;
	}
	return targetKey(origin, repository, Number(number));
}

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const linked = await pr.linkedIssues();
	const commits = await pr.commits();
	if (!linked || !commits) {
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

	const origin = /^https?:\/\/[^/]+/iu.exec(change.pr_url)?.[0] ?? "";
	const refs = [
		{ text: change.title ?? "", evidence: pr.evidence("title") },
		{ text: change.body ?? "", evidence: pr.evidence("body") },
		...commits.map(({ message, evidence }) => ({ text: message, evidence })),
	];
	const named = refs.flatMap(({ text, evidence }) =>
		[
			...text
				.replaceAll(/<!--[\s\S]*?-->/gu, " ")
				.matchAll(
					/https?:\/\/[^\s<>()[\],]+\/(?:issues|work_items)\/\d+|(?<![\w/.-])(?:(?<repo>[\w.-]+(?:\/[\w.-]+)+))?#(?<number>[1-9]\d*)(?![\w]|\.\d)/gu,
				),
		].map((match) => ({
			text: match[0],
			key:
				match.groups?.number === undefined
					? issueTarget(match[0])
					: targetKey(
							origin,
							match.groups.repo ?? change.repository_full_name,
							Number(match.groups.number),
						),
			evidence,
		})),
	);
	const branch = /(?:^|\/)(?<number>[1-9]\d*)-/u.exec(change.source_branch);
	if (branch) {
		named.push({
			text: branch[0],
			key: targetKey(origin, change.repository_full_name, Number(branch.groups?.number)),
			evidence: pr.evidence("source_branch"),
		});
	}
	const items = linked.items.map((item) => ({
		...item,
		key: item.url === undefined ? null : issueTarget(item.url),
	}));
	const references = named.map((ref) => ({
		...ref,
		target: items.findIndex((item) => item.key !== null && item.key === ref.key),
	}));
	const facts = JSON.stringify({
		change,
		references,
		items,
		unresolved: linked.unresolved,
		otherRepositories: linked.otherRepositories,
	});
	return agent(
		`${judge(practice)}\nVerify each plausible reference against its own issue. A target index of -1 means no captured match.`,
		{
			phase: "Match issue references to targets",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
		},
	);
}
