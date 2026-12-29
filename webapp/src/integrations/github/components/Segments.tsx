import { cn } from "cn";
import { useId } from "react";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

/** One choice per group. Native radios support arrow keys and text zoom. */
export function GitHubSegments<T extends string>({
	label,
	options,
	value,
	onChange,
}: {
	label: string;
	options: readonly T[];
	value: T;
	onChange: (value: T) => void;
}) {
	const name = useId();
	return (
		<fieldset className={cn(s.base, p.segments)}>
			<legend className="sr-only">{label}</legend>
			{options.map((option) => (
				<label key={option}>
					<input
						type="radio"
						name={name}
						checked={value === option}
						onChange={() => onChange(option)}
						className="sr-only"
					/>
					<span>{option}</span>
				</label>
			))}
		</fieldset>
	);
}
