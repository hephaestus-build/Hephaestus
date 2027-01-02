import { cn } from "cn";
import { Connect } from "@/integrations/slack/foundations/glyphs";
import s from "@/integrations/slack/foundations/Colors.module.css";
import p from "@/integrations/slack/foundations/tokens.module.css";

export function External({ organization }: { organization: string | true }) {
	return (
		<div className={cn(s.root, p.external)}>
			<Connect />
			<span>
				{organization === true ? (
					"People from outside your organization are in this channel"
				) : (
					<>
						<bdi>{organization}</bdi> is in this channel
					</>
				)}
			</span>
		</div>
	);
}
