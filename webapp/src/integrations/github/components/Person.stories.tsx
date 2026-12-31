import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubIdentity } from "@/integrations/github/components/Identity";
import * as f from "@/integrations/github/foundations/fixtures";

const personExample = (r: Register) => (
	<GitHubIdentity actor={{ ...f.author, role: "Author" }} register={r} />
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Identify a person or app and its relationship to the work. */
export const Default = meta.story({ render: () => personExample("native") });
export const Roles = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubIdentity actor={{ ...f.reviewer, role: "Member" }} />
			<GitHubIdentity actor={{ ...f.maintainer, role: "Owner" }} />
			<GitHubIdentity actor={{ ...f.author, role: "First-time contributor" }} />
			<GitHubIdentity actor={{ ...f.reviewer, role: "Contributor" }} />
			<GitHubIdentity actor={{ ...f.maintainer, role: "Collaborator" }} />
			<GitHubIdentity actor={{ ...f.reviewer, role: "Code owner" }} />
		</div>
	),
});
export const Groups = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubIdentity actor={f.team} />
			<GitHubIdentity
				actor={{ kind: "organization", login: "harbor-notes", avatar: f.team.avatar }}
			/>
		</div>
	),
});
export const Automation = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubIdentity actor={f.bot} />
			<GitHubIdentity actor={f.app} />
		</div>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => personExample("compact"),
});
