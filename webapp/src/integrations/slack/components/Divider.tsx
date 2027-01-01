import { cn } from "cn";
import { ChevronDownIcon } from "lucide-react";
import { icon } from "@/integrations/slack/foundations/metrics";
import s from "@/integrations/slack/foundations/Colors.module.css";
import v from "@/integrations/slack/items/thread/conversation.module.css";

export function Divider({ day }: { day?: string }) {
	if (day === undefined) {
		return <div className={cn(s.root, v.unread)}>New</div>;
	}
	return (
		<div className={cn(s.root, v.date)}>
			<span>
				{day}
				<ChevronDownIcon aria-hidden size={icon.caret} />
			</span>
		</div>
	);
}
