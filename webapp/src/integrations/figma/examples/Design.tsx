import { cn } from "cn";
import type { NativeState, Register } from "@/integrations/define-integration";
import { changed, devStates, type Handoff } from "@/integrations/figma/components/states";
import { SymbolIcon, type SymbolName } from "@/integrations/figma/foundations/glyphs";
import s from "@/integrations/figma/foundations/tokens.module.css";

export interface Surface {
	register?: Register;
}

export function State({ value, register = "native" }: Surface & { value: NativeState }) {
	const Icon = value.icon;
	return (
		<span className={cn(s.root, s.status, value.ink)} data-register={register}>
			<Icon aria-hidden size={14} />
			<span>{value.label}</span>
		</span>
	);
}

export function DevStatus({ handoff, register = "native" }: Surface & { handoff: Handoff }) {
	const { status } = handoff;
	const edited = status !== "NONE" && handoff.changed === true;
	const current = devStates[status];
	const Icon = (edited ? changed : current).icon;
	return (
		<span className={cn(s.root, s.handoff)} data-register={register}>
			<span className={cn(s.inline, edited ? changed.ink : current.ink)}>
				<span className={s.devIcon} data-state={edited ? "CHANGED" : status}>
					<Icon aria-hidden size={13} />
				</span>
				<span>
					{current.label}
					{edited && <> · {changed.label}</>}
				</span>
			</span>
			{status !== "NONE" && handoff.note !== undefined && (
				<bdi className={s.subtitle}>{handoff.note}</bdi>
			)}
		</span>
	);
}

export interface PathPart {
	icon: SymbolName;
	name: string;
}
export function FigmaPath({
	parts,
	register = "native",
}: Surface & { parts: readonly PathPart[] }) {
	return (
		<span className={cn(s.root, s.path)} data-register={register}>
			{parts.map(({ icon, name }, index) => (
				<span className={s.inline} key={`${icon}/${index}`}>
					{index > 0 && <span className={s.muted}>/</span>}
					<SymbolIcon name={icon} size={14} />
					<bdi>{name}</bdi>
				</span>
			))}
		</span>
	);
}
