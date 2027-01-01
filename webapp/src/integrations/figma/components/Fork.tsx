import { cn } from "cn";
import f from "./Fork.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

/** Each exit meets the center of the adjoining half of the grid. */
export function Fork({
	labels,
	decorative,
}: {
	labels: readonly [string, string];
	decorative?: boolean;
}) {
	return (
		<span aria-hidden={decorative} dir="ltr" className={cn(s.root, f.fork)}>
			<svg aria-hidden className={f.wide} viewBox="0 0 100 100" preserveAspectRatio="none">
				<path d="M1 50H18Q25 50 25 43V32Q25 25 32 25H98" />
				<path strokeDasharray="5 4" d="M18 50Q25 50 25 57V68Q25 75 32 75H98" />
			</svg>
			<svg aria-hidden className={f.narrow} viewBox="0 0 100 100" preserveAspectRatio="none">
				<path d="M50 1V18Q50 25 43 25H32Q25 25 25 32V98" />
				<path strokeDasharray="5 4" d="M50 18Q50 25 57 25H68Q75 25 75 32V98" />
			</svg>
			{labels.map((label, i) => (
				<bdi key={`${i}-${label}`}>{label}</bdi>
			))}
			<i aria-hidden />
			<i aria-hidden />
		</span>
	);
}
