import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Badge } from "@/integrations/gitlab/components/Badge";
import { GitLabAvatar, type Actor } from "@/integrations/gitlab/components/Identity";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { state } from "@/integrations/gitlab/components/states";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { ci } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function GitLabProject({
	path,
	visibility,
	host,
	register,
}: {
	path: string;
	visibility?: "Private" | "Internal" | "Public";
	host?: string;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.row)}>
			<icon.Project size={register === "native" ? glSize.large : glSize.icon} />
			<span className={css.stack}>
				{host !== undefined && (
					<bdi dir="ltr" className={css.subtle}>
						{host}
					</bdi>
				)}
				<bdi dir="ltr" className={css.strong}>
					{path}
				</bdi>
			</span>
			{visibility && (
				<span className={css.tag}>
					{visibility === "Private" && <icon.Lock size={glSize.micro} />}
					{visibility}
				</span>
			)}
		</div>
	);
}

export function GitLabCommit({
	sha,
	title,
	by,
	age,
	result,
	register,
}: {
	sha: string;
	title: string;
	by: Actor;
	age: string;
	result?: keyof typeof ci;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.row)}>
			<icon.Commit />
			<div className={cn(css.stack, css.grow)}>
				<bdi className={css.strong}>{title}</bdi>
				<div className={cn(css.row, css.subtle)}>
					<GitLabAvatar actor={by} size={glSize.icon} />
					{by.name} authored {age}
				</div>
			</div>
			{result && <Badge value={ci[result]} register={register} />}
			<GitLabReference value={{ kind: "commit", sha }} register={register} />
		</div>
	);
}

export const environments = {
	available: state("Available", icon.StatusSuccess, tone.success),
	stopping: state("Stopping", icon.StatusRunningOutline, tone.warning),
	stopped: state("Stopped", icon.StatusStopped),
};
export function GitLabEnvironment({
	name,
	phase,
	sha,
	age,
	register,
}: {
	name: string;
	phase: keyof typeof environments;
	sha: string;
	age: string;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.row)}>
			<icon.Environment />
			<bdi className={css.strong}>{name}</bdi>
			<Badge value={environments[phase]} register={register} />
			<span className={css.subtle}>Last deployment {age}</span>
			<GitLabReference value={{ kind: "commit", sha }} register={register} />
		</div>
	);
}
