import { cn } from "cn";
import { CircleCheckIcon, CircleAlertIcon, LoaderCircleIcon } from "lucide-react";
import { icon } from "@/integrations/slack/foundations/metrics";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

const phases = {
	in_progress: { label: "In progress", glyph: LoaderCircleIcon, ink: s.blue },
	complete: { label: "Complete", glyph: CircleCheckIcon, ink: s.green },
	error: { label: "Error", glyph: CircleAlertIcon, ink: s.red },
};
export type TaskStatus = keyof typeof phases;
export function Progress({ status }: { status: TaskStatus }) {
	const { label, glyph: Glyph, ink } = phases[status];
	return (
		<span className={cn(s.root, s.line, ink, b.phase)}>
			<Glyph size={icon.heading} aria-hidden />
			{label}
		</span>
	);
}
