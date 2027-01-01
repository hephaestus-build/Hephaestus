import { RepoIcon, LockIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Label as Badge } from "./Label";
import { GitHubBranch } from "./Reference";
import c from "@/integrations/github/foundations/Pieces.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export interface GitHubPath {
	repository: string;
	visibility?: "Private" | "Internal" | "Public";
	ref?: string;
	path?: string;
}
export function GitHubBreadcrumbs({
	place,
	register = "native",
}: {
	place: GitHubPath;
	register?: Register;
}) {
	const Icon = place.visibility === "Private" ? LockIcon : RepoIcon;
	const parts = place.repository.split("/");
	const path = place.path?.split("/");
	return (
		<div className={cn(s.base, s.group, register === "compact" && s.compact)}>
			<div className={cn(s.line, c.path)} dir="ltr">
				<Icon className={s.muted} />
				{parts.map((part, index) => (
					<span className={s.line} key={index}>
						{index > 0 && <span className={s.muted}>/</span>}
						<bdi className={index === parts.length - 1 ? s.at : undefined}>{part}</bdi>
					</span>
				))}
				{place.visibility && <Badge text={place.visibility} tone="secondary" />}
			</div>
			{place.ref !== undefined && <GitHubBranch name={place.ref} />}
			{path && (
				<div className={cn(s.line, c.path)} dir="ltr">
					{path.map((part, i) => (
						<span className={s.line} key={i}>
							{i > 0 && <span className={s.muted}>/</span>}
							<bdi className={i === path.length - 1 ? s.at : s.link}>{part}</bdi>
						</span>
					))}
				</div>
			)}
		</div>
	);
}
