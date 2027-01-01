import { cn } from "cn";
import { LoaderCircleIcon } from "lucide-react";
import { icon } from "@/integrations/slack/foundations/metrics";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

/** A read-only specimen of a Block Kit action. The containing excerpt opens the original. */
export function Button({
	label,
	variant = "default",
	state = "rest",
}: {
	label: string;
	variant?: "default" | "primary" | "danger";
	state?: "rest" | "hover" | "focus" | "pressed" | "disabled" | "loading";
}) {
	return (
		<span className={cn(s.root, b.button)} data-variant={variant} data-state={state}>
			{state === "loading" && (
				<>
					<LoaderCircleIcon size={icon.standard} aria-hidden />
					<span className="sr-only">Loading </span>
				</>
			)}
			{state === "disabled" && <span className="sr-only">Disabled </span>}
			{label}
		</span>
	);
}
