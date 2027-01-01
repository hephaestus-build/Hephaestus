import { AlertIcon, InfoIcon, CheckCircleIcon, StopIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import c from "@/integrations/github/foundations/Pieces.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

const kinds = { info: InfoIcon, warning: AlertIcon, critical: StopIcon, success: CheckCircleIcon };
export function GitHubBanner({
	tone,
	title,
	detail,
	register = "native",
}: {
	tone: keyof typeof kinds;
	title: string;
	detail?: string;
	register?: Register;
}) {
	const Icon = kinds[tone];
	return (
		<div className={cn(s.base, c.banner, register === "compact" && s.compact)} data-tone={tone}>
			<Icon aria-hidden />
			<div>
				<b dir="auto">{title}</b>
				{detail !== undefined && <div dir="auto">{detail}</div>}
			</div>
		</div>
	);
}
