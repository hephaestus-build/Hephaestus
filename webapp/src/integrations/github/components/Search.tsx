import { SearchIcon } from "@primer/octicons-react";
import { cn } from "cn";
import p from "@/integrations/github/foundations/Parts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

/** Use the native search field for its keyboard clear action. */
export function Search({
	label,
	value,
	onChange,
	disabled = false,
}: {
	label: string;
	value: string;
	onChange: (value: string) => void;
	disabled?: boolean;
}) {
	return (
		<div className={cn(s.base, s.line, p.search)}>
			<SearchIcon aria-hidden className={s.muted} />
			<input
				type="search"
				autoComplete="off"
				aria-label={label}
				placeholder={label}
				disabled={disabled}
				value={value}
				onChange={(event) => onChange(event.target.value)}
			/>
		</div>
	);
}
