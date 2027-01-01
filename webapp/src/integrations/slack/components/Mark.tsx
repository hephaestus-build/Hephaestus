import type { ComponentProps } from "react";
import type { Glyph } from "@/domain/integrations/contract/define-integration";
import { icon } from "@/integrations/slack/foundations/metrics";
import s from "@/integrations/slack/foundations/Brand.module.css";

export function Octothorpe() {
	return (
		<>
			<g className={s.pink}>
				<path d="M49,79.2c0,4.2-3.4,7.5-7.5,7.5s-7.5-3.4-7.5-7.5s3.4-7.5,7.5-7.5H49V79.2z" />
				<path d="M52.8,79.2c0-4.2,3.4-7.5,7.5-7.5s7.5,3.4,7.5,7.5v18.9c0,4.2-3.4,7.5-7.5,7.5s-7.5-3.4-7.5-7.5V79.2z" />
			</g>
			<g className={s.blue}>
				<path d="M60.4,49c-4.2,0-7.5-3.4-7.5-7.5s3.4-7.5,7.5-7.5s7.5,3.4,7.5,7.5V49H60.4z" />
				<path d="M60.4,52.8c4.2,0,7.5,3.4,7.5,7.5s-3.4,7.5-7.5,7.5H41.5c-4.2,0-7.5-3.4-7.5-7.5s3.4-7.5,7.5-7.5H60.4z" />
			</g>
			<g className={s.green}>
				<path d="M90.5,60.4c0-4.2,3.4-7.5,7.5-7.5c4.2,0,7.5,3.4,7.5,7.5s-3.4,7.5-7.5,7.5h-7.5V60.4z" />
				<path d="M86.8,60.4c0,4.2-3.4,7.5-7.5,7.5s-7.5-3.4-7.5-7.5V41.5c0-4.2,3.4-7.5,7.5-7.5s7.5,3.4,7.5,7.5V60.4z" />
			</g>
			<g className={s.yellow}>
				<path d="M79.2,90.5c4.2,0,7.5,3.4,7.5,7.5c0,4.2-3.4,7.5-7.5,7.5s-7.5-3.4-7.5-7.5v-7.5H79.2z" />
				<path d="M79.2,86.8c-4.2,0-7.5-3.4-7.5-7.5s3.4-7.5,7.5-7.5h18.9c4.2,0,7.5,3.4,7.5,7.5s-3.4,7.5-7.5,7.5H79.2z" />
			</g>
		</>
	);
}

export function Mark({
	size = icon.feature,
	className,
	"aria-hidden": hidden = true,
}: ComponentProps<Glyph>) {
	return (
		<svg
			viewBox="34 34 71.6 71.6"
			width={size}
			height={size}
			className={className}
			aria-hidden={hidden}
			role={hidden ? undefined : "img"}
			aria-label={hidden ? undefined : "Slack"}
		>
			<Octothorpe />
		</svg>
	);
}
