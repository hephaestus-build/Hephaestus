import { cn } from "cn";
import type { WorkCommits } from "@/api/types.gen";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { GitLabAlert } from "./Alert";
import { CommitRef } from "./CommitRef";
import { Person } from "./Person";
import { Age } from "./Timestamp";
import page from "./WorkPage.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

/** The commits of the merge request, the newest first as in GitLab. */
export function CommitsPanel({
	commits: { commits, partial },
	level,
}: {
	commits: WorkCommits;
	level: 2 | 3;
}) {
	const Title = `h${level}` as const;
	return (
		<section className={cn(css.stack, page.block)} aria-label="Commits">
			<Title className={page.sectionTitle}>Commits</Title>
			{partial && <GitLabAlert variant="info" text="Only some commits are available." />}
			<ol className={cn(css.panel, page.commits)}>
				{[...commits].reverse().map(({ sha, title, authoredAt, author, url }) => (
					<li key={sha}>
						<div className={cn(css.stack, css.grow)}>
							<ProviderLink href={url}>
								<bdi className={css.strong}>{title}</bdi>
							</ProviderLink>
							<span className={css.row}>
								{author && <Person user={author} />}
								<span className={css.subtle}>
									authored <Age at={authoredAt} />
								</span>
							</span>
						</div>
						<CommitRef sha={sha} url={url} label={`Copy commit hash ${sha.slice(0, 8)}`} />
					</li>
				))}
			</ol>
		</section>
	);
}
