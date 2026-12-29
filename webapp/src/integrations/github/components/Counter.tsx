import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

/** Omit a counter if its value is unknown. A reported zero stays visible. */
export function Counter({
	count,
	variant = "secondary",
}: {
	count: number;
	variant?: "primary" | "secondary";
}) {
	return (
		<span className={cn(s.base, s.count, p.counter)} data-variant={variant}>
			{formatNumber(count)}
		</span>
	);
}
