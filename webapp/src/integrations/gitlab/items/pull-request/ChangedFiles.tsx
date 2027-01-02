import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Progress } from "@/integrations/gitlab/components/Progress";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { GitLabCheckCircleIcon } from "@/integrations/gitlab/foundations/gitlab-icons";
import {
	FileAddition,
	FileDeletion,
	FileModified,
	History,
} from "@/integrations/gitlab/foundations/glyphs";
import { formatNumber } from "@/lib/numbers";
import { GitLabDiffStat } from "./DiffStat";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const modes = {
	added: { icon: FileAddition, ink: tone.success },
	deleted: { icon: FileDeletion, ink: tone.danger },
	modified: { icon: FileModified, ink: tone.info },
	renamed: { icon: FileModified, ink: tone.warning },
};
export type ChangedFile = {
	path: string;
	viewed: boolean;
	additions?: number;
	deletions?: number;
	generated?: boolean;
} & ({ kind: "renamed"; from: string } | { kind: Exclude<keyof typeof modes, "renamed"> });

export function GitLabChangedFiles({
	files,
	base,
	head,
	register,
}: {
	files: readonly ChangedFile[];
	base: string;
	head: string;
	register: Register;
}) {
	const viewed = files.filter((item) => item.viewed).length;
	return (
		<div className={cn(css.base, css.panel, register === "compact" && css.dense)}>
			<div className={css.bar}>
				<History />
				<b>Changes</b>
				<GitLabReference register={register} value={{ kind: "commit", sha: base }} /> to{" "}
				<GitLabReference register={register} value={{ kind: "commit", sha: head }} />
			</div>
			<div className={css.inset}>
				{files.length > 0 ? (
					<>
						{formatNumber(viewed)} of {formatNumber(files.length)} files viewed
						<Progress label="Files viewed" count={viewed} total={files.length} tone="info" />
					</>
				) : (
					"No changes"
				)}
			</div>
			{files.map((file) => {
				const { icon: Icon, ink } = modes[file.kind];
				return (
					<div className={cn(css.rule, css.file)} key={file.path}>
						<span role="img" aria-label={file.kind}>
							<Icon className={ink} />
						</span>
						<div className={css.stack}>
							<bdi className={css.code}>
								{file.kind === "renamed" && <>{file.from} → </>}
								{file.path}
							</bdi>
							<div className={css.row}>
								<GitLabDiffStat additions={file.additions} deletions={file.deletions} />
								{file.generated === true && <span className={css.tag}>Generated</span>}
								{file.viewed && (
									<span className={cn(css.pair, css.subtle)}>
										<GitLabCheckCircleIcon className={tone.success} />
										Viewed
									</span>
								)}
							</div>
						</div>
					</div>
				);
			})}
		</div>
	);
}
