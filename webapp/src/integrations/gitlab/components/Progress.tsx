import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function Progress({
	label,
	count,
	total,
	tone = "success",
}: {
	label: string;
	count: number;
	total: number;
	tone?: "success" | "info" | "danger" | "warning";
}) {
	if (total <= 0 || count < 0 || count > total) {
		return null;
	}
	return (
		<progress
			className={cn(css.base, parts.progress)}
			data-tone={tone}
			aria-label={label}
			aria-valuetext={`${formatNumber(count)} of ${formatNumber(total)}`}
			value={count}
			max={total}
		/>
	);
}
