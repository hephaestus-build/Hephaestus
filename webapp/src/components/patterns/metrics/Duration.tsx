import { shortDuration, spokenDuration } from "./age-scale";

/** An age or a duration: short for the eye, "5 h", and with its unit written out for a screen reader. */
export function Duration({ ms }: { ms: number }) {
	return (
		<>
			<span aria-hidden>{shortDuration(ms)}</span>
			<span className="sr-only">{spokenDuration(ms)}</span>
		</>
	);
}
