import {
	CheckIcon,
	DiffAddedIcon,
	DiffModifiedIcon,
	DiffRemovedIcon,
	DiffRenamedIcon,
	FileCodeIcon,
	FileDirectoryFillIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/integrations/define-integration";
import s from "@/integrations/github/foundations/Primer.module.css";
import w from "@/integrations/github/items/pull-request/Work.module.css";

const changes = {
	Added: { icon: DiffAddedIcon, tone: s.green },
	Removed: { icon: DiffRemovedIcon, tone: s.red },
	Modified: { icon: DiffModifiedIcon, tone: s.amber },
	Renamed: { icon: DiffRenamedIcon, tone: s.blue },
};
export type GitHubFile =
	| { name: string; depth: number; kind: "directory" }
	| { name: string; depth: number; kind: "file"; change?: keyof typeof changes; viewed?: boolean };
export function GitHubFiles({
	files,
	register = "native",
}: {
	files: readonly GitHubFile[];
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.stack, register === "compact" && s.compact)}>
			{files.map((file, i) => {
				const folder = file.kind === "directory";
				const status = !folder && file.change ? changes[file.change] : undefined;
				const Icon = folder ? FileDirectoryFillIcon : FileCodeIcon;
				return (
					<div className={cn(s.group, w.file)} key={i} style={{ "--depth": file.depth }}>
						<Icon className={folder ? cn(s.ink, s.blue) : s.muted} />
						<bdi className={s.grow} dir="ltr">
							{file.name}
						</bdi>
						{!folder && file.viewed === true && <CheckIcon aria-label="Viewed" />}
						{!folder && status && (
							<status.icon aria-label={file.change} className={cn(s.ink, status.tone)} />
						)}
					</div>
				);
			})}
		</div>
	);
}
