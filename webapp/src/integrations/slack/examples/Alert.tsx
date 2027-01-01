import { cn } from "cn";
import { InfoIcon, TriangleAlertIcon, CircleCheckIcon, CircleXIcon } from "lucide-react";
import { icon } from "@/integrations/slack/foundations/metrics";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

const levels = {
	default: InfoIcon,
	info: InfoIcon,
	warning: TriangleAlertIcon,
	error: CircleXIcon,
	success: CircleCheckIcon,
};
export function Alert({ level = "default", text }: { level?: keyof typeof levels; text: string }) {
	const Glyph = levels[level];
	return (
		<div className={cn(s.root, b.alert)} data-level={level}>
			<Glyph size={icon.heading} aria-hidden />
			<span className="sr-only">{level} </span>
			<span>{text}</span>
		</div>
	);
}
