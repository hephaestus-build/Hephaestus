import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export function Progress({
	value,
	total,
	label,
	size = "medium",
}: {
	value: number;
	total: number;
	label: string;
	size?: "small" | "medium" | "large";
}) {
	if (
		!Number.isFinite(total) ||
		!Number.isFinite(value) ||
		total <= 0 ||
		value < 0 ||
		value > total
	) {
		return null;
	}
	const count = `${formatNumber(value)} of ${formatNumber(total)}`;
	return (
		<progress
			className={cn(s.base, p.progress)}
			data-size={size}
			value={value}
			max={total}
			aria-label={label}
			aria-valuetext={count}
		>
			{count}
		</progress>
	);
}
