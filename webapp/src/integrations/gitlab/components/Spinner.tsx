import { cn } from "cn";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export function Spinner({ label }: { label: string }) {
	return (
		<span role="status" className={cn(css.base, parts.spinner)}>
			<span className="sr-only">{label}</span>
		</span>
	);
}
