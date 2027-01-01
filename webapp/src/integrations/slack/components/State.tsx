import { cn } from "cn";
import { icon } from "@/integrations/slack/foundations/metrics";
import { messageState, channelState, huddleState } from "./states";
import s from "@/integrations/slack/foundations/Colors.module.css";

const statuses = { ...messageState, ...channelState, ...huddleState };
export function State({ value }: { value: keyof typeof statuses }) {
	const { label, icon: Glyph, ink } = statuses[value];
	return (
		<span className={cn(s.root, s.line, ink)}>
			<Glyph size={icon.standard} aria-hidden />
			{label}
		</span>
	);
}
