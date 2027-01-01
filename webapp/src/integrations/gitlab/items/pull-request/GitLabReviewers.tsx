import { cn } from "cn";
import type { ReactNode } from "react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Badge } from "@/integrations/gitlab/components/Badge";
import { GitLabAvatar, type Actor } from "@/integrations/gitlab/components/Identity";
import { StatusHint } from "@/integrations/gitlab/components/State";
import { review } from "@/integrations/gitlab/components/states";
import { formatNumber } from "@/lib/numbers";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface Reviewer {
	label?: ReactNode;
	actor: Actor;
	verdict: keyof typeof review;
}

export function GitLabReviewers({
	reviewers,
	register,
	level,
}: {
	reviewers: readonly Reviewer[];
	register: Register;
	/** Set it where the list is a section of a page. */
	level?: 2 | 3;
}) {
	const Title = level === undefined ? "b" : (`h${level}` as const);
	return (
		<div className={cn(css.base, css.reviewers, register === "compact" && css.dense)}>
			<Title className={css.strong}>
				{reviewers.length === 1 ? "Reviewer" : `${formatNumber(reviewers.length)} Reviewers`}
			</Title>
			{reviewers.map(({ actor, verdict, label }) => {
				const value = review[verdict];
				const Icon = value.icon;
				return (
					<div key={actor.id ?? actor.handle} className={css.reviewer}>
						<GitLabAvatar actor={actor} />
						<bdi className={css.grow}>{label ?? actor.name}</bdi>
						{register === "native" ? (
							<StatusHint label={`${actor.name} · ${value.label}`}>
								<Icon className={value.ink === tone.neutral ? css.strongInk : value.ink} />
							</StatusHint>
						) : (
							<Badge value={value} register="compact" />
						)}
					</div>
				);
			})}
		</div>
	);
}
