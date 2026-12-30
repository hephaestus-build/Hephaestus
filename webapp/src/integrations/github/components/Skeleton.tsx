import { cn } from "cn";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

/** Use only while an authorized read is in progress. */
export function Skeleton({
	label,
	avatar = false,
	lines = 2,
}: {
	label: string;
	avatar?: boolean;
	lines?: 1 | 2 | 3;
}) {
	return (
		<div role="status" className={cn(s.base, s.group, p.loading)}>
			<span className="sr-only">{label}</span>
			{avatar && <span aria-hidden className={p.loadingFace} />}
			<div className={cn(s.grow, s.stack)} aria-hidden>
				{Array.from({ length: lines }, (_, i) => (
					<span key={i} className={p.loadingLine} />
				))}
			</div>
		</div>
	);
}
