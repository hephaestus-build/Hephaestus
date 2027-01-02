import { cn } from "cn";
import s from "@/integrations/github/foundations/Primer.module.css";

export interface GitHubTag {
	name: string;
	color: string;
}

function luminance(hex: string) {
	function channel(offset: number) {
		const value = Number.parseInt(hex.slice(offset, offset + 2), 16) / 255;
		return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
	}
	return 0.2126 * channel(0) + 0.7152 * channel(2) + 0.0722 * channel(4);
}
// A solid label needs 4.5:1 against Primer's light foreground.
const solidThreshold = 4.5 * (luminance("1f2328") + 0.05) - 0.05;

export function RepositoryLabel({ label }: { label: GitHubTag }) {
	const valid = /^[\da-f]{6}$/iu.test(label.color);
	return (
		<bdi
			className={cn(s.base, valid ? s.token : s.pill)}
			data-solid={(valid && luminance(label.color) >= solidThreshold) || undefined}
			style={valid ? { "--label": `#${label.color}` } : undefined}
		>
			<span className="sr-only">Label </span>
			{label.name}
		</bdi>
	);
}
