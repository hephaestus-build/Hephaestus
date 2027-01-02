import {
	AlertIcon,
	FileCodeIcon,
	GitBranchIcon,
	GitCommitIcon,
	LockIcon,
	RepoIcon,
	ServerIcon,
	TagIcon,
	TrashIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import { OutboundMark } from "@/components/ui/inline-link";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { address } from "@/lib/external-address";
import { Mention } from "./Mention";
import s from "@/integrations/github/foundations/Primer.module.css";

export type GitHubPlace =
	| { kind: "number"; number: number; repository?: string }
	| { kind: "commit"; sha: string; repository?: string }
	| { kind: "repository"; name: string; host?: string }
	| { kind: "branch" | "tag"; name: string }
	| { kind: "lines"; path: string; start: number; end?: number; commit: string }
	| { kind: "mention"; login: string }
	| { kind: "ambiguous"; number: number; repositories: readonly string[] }
	| { kind: "unavailable" | "deleted" };

export function GitHubBranch({ name }: { name: string }) {
	return (
		<bdi dir="ltr" className={cn(s.base, s.branch)}>
			{name}
		</bdi>
	);
}

function Location({ place }: { place: GitHubPlace }) {
	switch (place.kind) {
		case "repository": {
			return (
				<>
					{place.host !== undefined && (
						<>
							<ServerIcon />
							<bdi dir="ltr">{place.host}</bdi> ·{" "}
						</>
					)}
					<RepoIcon />
					<bdi dir="ltr">{place.name}</bdi>
				</>
			);
		}
		case "number": {
			return (
				<bdi className={s.link} dir="ltr">
					{`${place.repository ?? ""}#${place.number}`}
				</bdi>
			);
		}
		case "commit": {
			return (
				<>
					<GitCommitIcon />
					<code dir="ltr">
						{place.repository !== undefined && `${place.repository}@`}
						{place.sha}
					</code>
				</>
			);
		}
		case "branch": {
			return (
				<>
					<GitBranchIcon />
					<GitHubBranch name={place.name} />
				</>
			);
		}
		case "tag": {
			return (
				<>
					<TagIcon />
					<bdi dir="ltr">{place.name}</bdi>
				</>
			);
		}
		case "mention": {
			return <Mention login={place.login} />;
		}
		case "lines": {
			return (
				<>
					<FileCodeIcon />
					<code dir="ltr">
						{place.path}#L{place.start}
						{place.end !== undefined && place.end !== place.start && `-L${place.end}`}
					</code>
					<span className={s.muted}>at</span>
					<code>{place.commit}</code>
				</>
			);
		}
		case "unavailable": {
			return (
				<>
					<LockIcon />
					Reference unavailable
				</>
			);
		}
		case "deleted": {
			return (
				<>
					<TrashIcon />
					Deleted
				</>
			);
		}
		case "ambiguous": {
			return (
				<>
					<AlertIcon />
					<bdi>#{place.number}</bdi> in{" "}
					{place.repositories.map((name) => (
						<bdi key={name} className={s.pill}>
							{name}
						</bdi>
					))}
				</>
			);
		}
	}
}

/** Only an authorized, explicit destination can make a reference a link. */
export function GitHubReference({
	place,
	href,
	register = "native",
}: {
	place: GitHubPlace;
	href?: string;
	register?: Register;
}) {
	const classes = cn(s.base, s.line, register === "compact" && s.compact);

	const url = address(href);
	if (
		url &&
		place.kind !== "ambiguous" &&
		place.kind !== "deleted" &&
		place.kind !== "unavailable"
	) {
		return (
			<a className={cn(classes, s.link)} href={url.href} target="_blank" rel="noopener noreferrer">
				<Location place={place} />
				<OutboundMark />
			</a>
		);
	}
	return (
		<span className={classes}>
			<Location place={place} />
		</span>
	);
}
