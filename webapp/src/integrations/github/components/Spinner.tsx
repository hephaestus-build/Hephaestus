import { cn } from "cn";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export function Spinner({
	label,
	size = "medium",
}: {
	label: string;
	size?: "small" | "medium" | "large";
}) {
	return (
		<span role="status" className={cn(s.base, p.busy)} data-size={size}>
			<svg aria-hidden viewBox="0 0 16 16" stroke="currentColor" strokeWidth="2" fill="none">
				<circle cx="8" cy="8" r="7" opacity=".2" />
				<path d="M8 1a7 7 0 0 1 7 7" strokeLinecap="round" />
			</svg>
			<span className="sr-only">{label}</span>
		</span>
	);
}
