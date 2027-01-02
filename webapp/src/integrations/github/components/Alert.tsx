import { InfoIcon, LightBulbIcon, ReportIcon, AlertIcon, StopIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import c from "@/integrations/github/foundations/Pieces.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

const levels = {
	Note: InfoIcon,
	Tip: LightBulbIcon,
	Important: ReportIcon,
	Warning: AlertIcon,
	Caution: StopIcon,
};
/** The caller supplies parsed text. No markdown or HTML is interpreted here. */
export function GitHubAlert({
	kind,
	body,
	register = "native",
}: {
	kind: keyof typeof levels;
	body: string;
	register?: Register;
}) {
	const Icon = levels[kind];
	return (
		<div
			className={cn(s.base, s.stack, c.alert, register === "compact" && s.compact)}
			data-kind={kind}
		>
			<b className={s.line}>
				<Icon aria-hidden />
				{kind}
			</b>
			<p dir="auto">{body}</p>
		</div>
	);
}
