import {
	BellIcon,
	GitPullRequestIcon,
	SearchIcon,
	LockIcon,
	AlertIcon,
	IssueOpenedIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { metrics } from "@/integrations/github/foundations/metrics";
import c from "@/integrations/github/foundations/Pieces.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

const icons = {
	inbox: BellIcon,
	pulls: GitPullRequestIcon,
	issues: IssueOpenedIcon,
	search: SearchIcon,
	private: LockIcon,
	failed: AlertIcon,
};
export function GitHubBlankslate({
	kind,
	title,
	detail,
	register = "native",
}: {
	kind: keyof typeof icons;
	title: string;
	detail?: string;
	register?: Register;
}) {
	const Icon = icons[kind];
	return (
		<div
			className={cn(s.base, s.stack, c.blank, register === "compact" && s.compact)}
			data-compact={register === "compact" || undefined}
		>
			<Icon
				className={s.muted}
				size={register === "compact" ? metrics.icon : metrics.large}
				aria-hidden
			/>
			<b>{title}</b>
			{detail !== undefined && <span className={s.muted}>{detail}</span>}
		</div>
	);
}
