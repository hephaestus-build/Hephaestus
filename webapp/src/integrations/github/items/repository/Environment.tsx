import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import s from "@/integrations/github/foundations/Primer.module.css";

import { ServerIcon, ShieldLockIcon } from "@primer/octicons-react";
import { GitHubIdentity, type GitHubActor } from "@/integrations/github/components/Identity";
import { GitHubBranch } from "@/integrations/github/components/Reference";
import { State } from "@/integrations/github/components/State";
import { checks, deployments } from "@/integrations/github/components/states";

export type EnvironmentReview =
	| { state: "WAITING"; requested: readonly GitHubActor[] }
	| { state: "APPROVED" | "REJECTED"; reviewer: GitHubActor; comment?: string };
export function GitHubEnvironment({
	name,
	branch,
	review,
	register = "native",
}: {
	name: string;
	branch: string;
	review: EnvironmentReview;
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.box, register === "compact" && s.compact)}>
			<div className={cn(s.group, s.head)}>
				<ServerIcon />
				<bdi className={s.at}>{name}</bdi>
				<GitHubBranch name={branch} />
			</div>
			<div className={cn(s.pad, s.stack)}>
				{review.state === "WAITING" ? (
					<>
						<div className={s.group}>
							<State state={deployments.WAITING} register={register} />
							<ShieldLockIcon />
							Required reviewers
						</div>
						{review.requested.map((actor) => (
							<GitHubIdentity key={actor.login} actor={actor} register={register} />
						))}
					</>
				) : (
					<>
						<div className={s.group}>
							<GitHubIdentity actor={review.reviewer} register={register} />
							{review.state === "APPROVED" ? (
								<span className={cn(s.ink, s.green, s.line)}>
									<checks.SUCCESS.icon />
									Approved
								</span>
							) : (
								<span className={cn(s.ink, s.red, s.line)}>
									<checks.FAILURE.icon />
									Rejected
								</span>
							)}
						</div>
						{review.comment !== undefined && <p dir="auto">{review.comment}</p>}
					</>
				)}
			</div>
		</div>
	);
}
