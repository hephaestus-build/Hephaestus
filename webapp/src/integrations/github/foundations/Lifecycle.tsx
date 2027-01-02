import { cn } from "cn";
import { GitHubIdentity } from "@/integrations/github/components/Identity";
import { Link } from "@/integrations/github/components/Link";
import { GitHubReference, GitHubBranch } from "@/integrations/github/components/Reference";
import { RepositoryLabel } from "@/integrations/github/components/RepositoryLabel";
import { State } from "@/integrations/github/components/State";
import { pulls, issues, checks, reviewers } from "@/integrations/github/components/states";
import { GitHubIssueType } from "@/integrations/github/items/issue/IssueType";
import { ProviderBoard } from "@/stories/integrations/ProviderBoard";
import { board } from "./board";
import { types, help, author, repository } from "./fixtures";
import { sources } from "./sources";
import g from "./Guide.module.css";
import s from "./Primer.module.css";

const themes = [
	["Light", s.lightSample],
	["Dark", s.darkSample],
] as const;
export function WorkAndState() {
	return (
		<div className={cn(s.base, g.guide)}>
			<section className={s.stack}>
				<h2>Work and state</h2>
				<p>
					GitHub uses the same number format for issues and pull requests. The icon tells them
					apart. A reviewer’s decision and the result of a check can change while the pull request
					stays open.
				</p>
				<div className={g.pair}>
					{themes.map(([name, theme]) => (
						<div key={name} className={cn(s.base, theme, g.card, s.stack)}>
							<div className={s.group}>
								<GitHubIdentity actor={author} /> opened{" "}
								<GitHubReference place={{ kind: "number", repository, number: 324 }} />
							</div>
							<div className={s.group}>
								{Object.values(pulls).map((state) => (
									<State key={state.label} state={state} />
								))}
							</div>
							<div className={s.group}>
								<State state={reviewers.APPROVED} />
								<State state={checks.IN_PROGRESS} />
								<GitHubBranch name="fix/night-ferry" />
							</div>
							<div className={cn(s.group, g.rule)}>
								<State state={issues.OPEN} register="compact" />
								<GitHubReference place={{ kind: "number", number: 317 }} />{" "}
								<GitHubIssueType type={types.bug} />
								<RepositoryLabel label={help} />
							</div>
						</div>
					))}
				</div>
				<p>
					“Bug” is an issue type from the organization. “help wanted” is a repository label. Darker
					labels use a tint when the standard foreground needs more contrast.
				</p>
			</section>
			<p>
				The examples use fictional project data. The board distinguishes facts available to
				Hephaestus from details that need a new read.
			</p>
			<div className={s.group}>
				<Link text="Status checks" href={sources.checks} />
				<Link text="Issue types" href={sources.types} />
				<Link text="Merge queue" href={sources.queue} />
				<Link text="State label" href={sources.state} />
			</div>
		</div>
	);
}

export function Lifecycle() {
	return <ProviderBoard board={board} />;
}
