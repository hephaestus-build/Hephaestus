import { cn } from "cn";
import s from "@/integrations/slack/foundations/Colors.module.css";
import p from "@/integrations/slack/foundations/tokens.module.css";

export function Badge({
	kind: role,
}: {
	kind: "App" | "Workflow" | "Single-Channel Guest" | "Multi-Channel Guest";
}) {
	if (role === "App" || role === "Workflow") {
		return <span className={cn(s.root, p.app)}>{role.toUpperCase()}</span>;
	}
	return (
		<span className={cn(s.root, p.guest)} role="img" aria-label={role}>
			{role === "Single-Channel Guest" ? "△" : "□"}
		</span>
	);
}
