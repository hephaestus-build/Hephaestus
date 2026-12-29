import { cn } from "cn";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

/** Each chord is a simultaneous key press. Multiple chords form a sequence. */
export function KeyboardShortcut({
	chords,
	size = "medium",
}: {
	chords: readonly (readonly string[])[];
	size?: "small" | "medium";
}) {
	return (
		<span className={cn(s.base, s.line)} dir="ltr">
			{chords.map((keys, index) => (
				<kbd key={index} data-size={size} className={p.chord}>
					{keys.join(" + ")}
				</kbd>
			))}
		</span>
	);
}
