import type { TeamInfo } from "@/api/types.gen";
import type { PlaceReference, Visible } from "@/lib/item-reference";
import { toWire } from "@/test/to-wire";

// Story and test fixtures use invented, explicitly identified sources. Application data comes from the API.
// Playwright loads these fixtures in Node, where the marks and styles cannot load.
const names = new Map([
	["GITHUB", "GitHub"],
	["GITLAB", "GitLab"],
	["SLACK", "Slack"],
	["OUTLINE", "Outline"],
	["FIGMA", "Figma"],
]);
const nouns = new Map([
	["scm.issue", "issue"],
	["scm.pull_request_review", "review"],
	["scm.file", "file"],
	["scm.check", "check"],
	["scm.label", "label"],
	["scm.branch", "branch"],
	["scm.commit", "commit"],
	["chat.thread", "thread"],
	["chat.message", "message"],
	["chat.channel", "channel"],
	["docs.document", "document"],
	["docs.collection", "collection"],
	["design.board", "board"],
	["design.section", "section"],
	["design.sticky", "sticky note"],
	["person", "person"],
	["user", "user"],
	["tool", "tool"],
	["team", "team"],
	["account", "account"],
	["identity", "account"],
	["connection", "connection"],
]);
function exampleNoun(kind: string, provider: string) {
	if (kind === "scm.pull_request") {
		return provider === "GITLAB"
			? { one: "merge request", many: "merge requests" }
			: { one: "pull request", many: "pull requests" };
	}
	if (kind === "scm.repository") {
		return provider === "GITLAB"
			? { one: "project", many: "projects" }
			: { one: "repository", many: "repositories" };
	}
	const one = nouns.get(kind) ?? "piece of work";
	if (one === "person") {
		return { one, many: "people" };
	}
	if (one === "branch") {
		return { one, many: "branches" };
	}
	return { one, many: one === "piece of work" ? "pieces of work" : `${one}s` };
}
export function exampleReference({
	provider,
	sourceKey,
	host,
	kind,
	id,
	noun,
	availability = "AVAILABLE",
	...details
}: Pick<Visible, "id" | "kind"> &
	Partial<Omit<Visible, "origin">> & {
		provider: string;
		sourceKey?: string;
		host?: string;
		place?: PlaceReference;
	}): Visible & { place?: PlaceReference } {
	const name = names.get(provider) ?? provider;
	return {
		availability,
		kind,
		id,
		noun: noun ?? exampleNoun(kind, provider),
		origin: { provider, name, host, sourceKey: sourceKey ?? `${provider}/${host ?? "cloud"}` },
		...details,
	};
}

export function exampleWireReference(input: Parameters<typeof exampleReference>[0]) {
	return toWire(exampleReference(input));
}

export function exampleTeam(
	team: Omit<
		TeamInfo,
		"reference" | "connectionId" | "host" | "kind" | "nativeId" | "path" | "providerId" | "roster"
	> & { reference: Visible },
): TeamInfo {
	const { origin } = team.reference;
	const group = origin.provider === "GITLAB";
	const host = origin.host ?? (group ? "gitlab.com" : "github.com");
	const githubKind = team.parentId === undefined ? "GITHUB_TEAM" : "GITHUB_CHILD_TEAM";
	const providerId = group ? team.id + 100 : 1;
	return {
		...team,
		host,
		providerId,
		connectionId: providerId,
		nativeId: team.id,
		kind: group ? "GITLAB_GROUP" : githubKind,
		path: group ? team.slug : `${team.organization ?? "example"}/${team.slug}`,
		roster: team.members.map((user) => ({ user, nativeId: user.id })),
	};
}
