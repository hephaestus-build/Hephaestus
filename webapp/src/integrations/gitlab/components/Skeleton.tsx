import { cn } from "cn";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function Skeleton({ label }: { label: string }) {
	return (
		<div className={cn(css.base, parts.skeleton)} role="status" aria-label={label}>
			<span />
			<span />
			<span />
		</div>
	);
}
