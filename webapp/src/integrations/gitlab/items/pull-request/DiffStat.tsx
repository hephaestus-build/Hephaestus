import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function GitLabDiffStat({
	additions,
	deletions,
}: {
	additions?: number;
	deletions?: number;
}) {
	if (additions === undefined && deletions === undefined) {
		return null;
	}
	return (
		<span dir="ltr" className={cn(css.base, css.pair, css.subtle)}>
			{additions !== undefined && (
				<bdi className={tone.success}>
					<span className="sr-only">Added lines </span>+{formatNumber(additions)}
				</bdi>
			)}
			{deletions !== undefined && (
				<bdi className={tone.danger}>
					<span className="sr-only">Deleted lines </span>−{formatNumber(deletions)}
				</bdi>
			)}
		</span>
	);
}
