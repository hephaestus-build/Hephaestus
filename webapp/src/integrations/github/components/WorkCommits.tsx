import { cn } from "cn";
import type { WorkCommits } from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { GitHubIdentity } from "./Identity";
import { GitHubReference } from "./Reference";
import { Timestamp } from "./Timestamp";
import { accountOf } from "./work-sidebar";
import p from "./WorkPage.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

/** The commits of the pull request, the oldest first as in GitHub. */
export function CommitsPanel({
	commits: { commits, partial },
	now,
}: {
	commits: WorkCommits;
	now: Date;
}) {
	return (
		<>
			{partial && <p className={s.muted}>Only some commits are available.</p>}
			<ol className={s.box} aria-label="Commits">
				{commits.map(({ sha, title, authoredAt, author, url }) => {
					const known = accountOf(author);
					return (
						<li key={sha} className={p.commit}>
							<div className={s.stack}>
								<ProviderLink href={url}>
									<bdi className={p.commitTitle}>{title}</bdi>
								</ProviderLink>
								<span className={cn(s.line, s.muted)}>
									{known && (
										<ProviderLink href={known.href}>
											<GitHubIdentity actor={known.actor} />
										</ProviderLink>
									)}
									authored <Timestamp at={authoredAt} asOf={now} />
								</span>
							</div>
							<span className={p.commitHash}>
								<ProviderLink href={url}>
									<GitHubReference place={{ kind: "commit", sha: sha.slice(0, 7) }} />
								</ProviderLink>
								<CopyButton value={sha} aria-label={`Copy commit hash ${sha.slice(0, 7)}`} />
							</span>
						</li>
					);
				})}
			</ol>
		</>
	);
}
