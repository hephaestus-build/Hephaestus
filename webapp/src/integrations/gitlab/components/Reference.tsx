import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { kinds } from "./states";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export type Reference =
	| { kind: keyof typeof kinds; iid: number; path?: string }
	| { kind: "snippet"; iid: number; path?: string }
	| { kind: "commit"; sha: string; path?: string }
	| {
			kind: "milestone" | "label" | "iteration" | "branch" | "environment" | "mention";
			name: string;
	  }
	| { kind: "ambiguous"; text: string }
	| { kind: "unavailable" | "removed" };

export function referenceText(ref: Reference): string {
	if ("iid" in ref) {
		const project = ref.path ?? "";
		const symbol = { mergeRequest: "!", epic: "&", snippet: "$" };
		if (ref.kind === "mergeRequest" || ref.kind === "epic" || ref.kind === "snippet") {
			return `${project}${symbol[ref.kind]}${ref.iid}`;
		}
		return `${project}#${ref.iid}`;
	}
	switch (ref.kind) {
		case "ambiguous": {
			return ref.text;
		}
		case "unavailable": {
			return "Unavailable";
		}
		case "removed": {
			return "Removed";
		}
		case "mention": {
			return `@${ref.name}`;
		}
		case "environment":
		case "branch": {
			return ref.name;
		}
		case "iteration": {
			return `*iteration:"${ref.name}"`;
		}
		case "milestone": {
			return `%"${ref.name}"`;
		}
		case "label": {
			return `~"${ref.name}"`;
		}
		case "commit": {
			return ref.path === undefined ? ref.sha : `${ref.path}@${ref.sha}`;
		}
	}
}

export function GitLabReference({ value, register }: { value: Reference; register: Register }) {
	const label = referenceText(value);
	const plain =
		value.kind === "ambiguous" || value.kind === "unavailable" || value.kind === "removed";
	const branch = value.kind === "branch";
	return (
		<span
			className={cn(
				css.base,
				css.reference,
				plain && css.plain,
				branch && css.branch,
				register === "native" && value.kind === "mention" && css.mention,
			)}
		>
			{branch && <icon.Branch size={glSize.inline} />}
			{value.kind === "environment" && <icon.Environment size={glSize.inline} />}
			{value.kind === "unavailable" && <icon.Lock size={glSize.inline} />}
			{value.kind === "removed" && <icon.BranchDeleted size={glSize.inline} />}
			{value.kind === "ambiguous" && <icon.QuestionO size={glSize.inline} />}
			<bdi dir="ltr" className={branch || value.kind === "commit" ? css.code : undefined}>
				{label}
			</bdi>
		</span>
	);
}

export function GitLabKind({
	item,
	register,
}: {
	item: { kind: keyof typeof kinds; iid: number; title: string };
	register: Register;
}) {
	const { label, icon: Icon } = kinds[item.kind];
	return (
		<div className={cn(css.base, register === "native" ? css.stack : css.row)}>
			<div className={css.row}>
				<Icon size={glSize.icon} />
				<span className={css.strong}>{label}</span>
				<GitLabReference value={{ kind: item.kind, iid: item.iid }} register={register} />
			</div>
			<bdi className={register === "native" ? undefined : css.subtle}>{item.title}</bdi>
		</div>
	);
}
